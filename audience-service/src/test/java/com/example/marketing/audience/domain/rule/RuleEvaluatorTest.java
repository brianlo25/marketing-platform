package com.example.marketing.audience.domain.rule;

import static com.example.marketing.audience.domain.rule.RawRuleNode.and;
import static com.example.marketing.audience.domain.rule.RawRuleNode.attribute;
import static com.example.marketing.audience.domain.rule.RawRuleNode.attributeIn;
import static com.example.marketing.audience.domain.rule.RawRuleNode.behavior;
import static com.example.marketing.audience.domain.rule.RawRuleNode.or;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.audience.domain.profile.MemberLevel;
import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.audience.domain.tag.TagCatalog;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RuleEvaluatorTest {

    /** 2026-11-11 10:00 in Asia/Taipei; "today" is 2026-11-11. */
    private static final Instant NOW = Instant.parse("2026-11-11T02:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 11);

    private final TagCatalog tags = RuleTestTags.catalog();

    private static UserProfile profile(MemberLevel level, String city, LocalDate birthDate, Instant registerAt,
                                       int orders) {
        return new UserProfile(1L, level, "F", birthDate, city, registerAt, orders, NOW);
    }

    private static UserProfile goldTaipei() {
        return profile(MemberLevel.GOLD, "台北市", LocalDate.of(1990, 11, 12), Instant.parse("2026-10-01T00:00:00Z"),
                0);
    }

    private boolean matches(RawRuleNode tree, UserFacts facts) {
        return RuleEvaluator.matches(RuleTreeCompiler.compileNew(tree, tags).root(), facts, NOW);
    }

    private static UserFacts facts(UserProfile profile) {
        return new UserFacts(profile.userId(), profile, Map.of(), BehaviorStats.EMPTY);
    }

    @ParameterizedTest(name = "member_level {0} {1} → {2}")
    @CsvSource({"GTE, GOLD, true", "GT, GOLD, false", "GT, SILVER, true", "LT, PLATINUM, true", "LTE, SILVER, false",
            "EQ, GOLD, true", "NE, GOLD, false"})
    void orderedEnumComparesByOptionOrder(String operator, String value, boolean expected) {
        assertThat(matches(attribute("member_level", operator, value), facts(goldTaipei()))).isEqualTo(expected);
    }

    @Test
    void stringAndListOperators() {
        UserFacts user = facts(goldTaipei());
        assertThat(matches(attribute("city", "EQ", "台北市"), user)).isTrue();
        assertThat(matches(attribute("city", "NE", "台北市"), user)).isFalse();
        assertThat(matches(attributeIn("city", "IN", List.of("新北市", "台北市")), user)).isTrue();
        assertThat(matches(attributeIn("city", "NOT_IN", List.of("新北市", "台北市")), user)).isFalse();
        assertThat(matches(attributeIn("gender", "IN", List.of("M", "U")), user)).isFalse();
    }

    @Test
    void derivedAgeRegisterDateAndNewCustomer() {
        // born 1990-11-12: still 35 on 2026-11-11
        UserFacts user = facts(goldTaipei());
        assertThat(matches(attribute("age", "EQ", 35), user)).isTrue();
        assertThat(matches(attributeIn("age", "BETWEEN", List.of(30, 35)), user)).isTrue();
        assertThat(matches(attribute("age", "GTE", 36), user)).isFalse();

        // registered 2026-10-01 08:00 Taipei → 41 days ago (2026-10-01 .. 2026-11-11 is 42 days including today)
        assertThat(matches(attribute("register_date", "WITHIN_LAST_DAYS", 42), user)).isTrue();
        assertThat(matches(attribute("register_date", "WITHIN_LAST_DAYS", 41), user)).isFalse();
        assertThat(matches(attribute("register_date", "AFTER", "2026-09-30"), user)).isTrue();
        assertThat(matches(attribute("register_date", "BEFORE", "2026-10-01"), user)).isFalse();
        assertThat(matches(attributeIn("register_date", "BETWEEN", List.of("2026-10-01", "2026-10-01")), user))
                .isTrue();

        assertThat(matches(attribute("is_new_customer", "IS_FALSE", null), user)).as("registered 41 days ago")
                .isTrue();
        UserFacts fresh = facts(profile(MemberLevel.NORMAL, "台南市", null, Instant.parse("2026-11-01T00:00:00Z"), 0));
        assertThat(matches(attribute("is_new_customer", "IS_TRUE", null), fresh)).isTrue();
        UserFacts freshWithOrder = facts(profile(MemberLevel.NORMAL, "台南市", null,
                Instant.parse("2026-11-01T00:00:00Z"), 1));
        assertThat(matches(attribute("is_new_customer", "IS_TRUE", null), freshWithOrder)).isFalse();
        assertThat(matches(attribute("total_order_count", "GTE", 1), freshWithOrder)).isTrue();
    }

    @Test
    void registerDateUsesTheTaipeiBusinessDay() {
        // 2026-11-10T16:30Z is 2026-11-11 00:30 in Taipei
        UserFacts user = facts(profile(MemberLevel.NORMAL, null, null, Instant.parse("2026-11-10T16:30:00Z"), 0));
        assertThat(matches(attribute("register_date", "WITHIN_LAST_DAYS", 1), user)).isTrue();
        assertThat(matches(attribute("register_date", "AFTER", "2026-11-10"), user)).isTrue();
    }

    @Test
    void missingValuesNeverMatchAndUnknownUsersAreOutside() {
        UserFacts noCity = facts(profile(MemberLevel.GOLD, null, null, NOW, 0));
        assertThat(matches(attribute("city", "EQ", "台北市"), noCity)).isFalse();
        assertThat(matches(attribute("city", "NE", "台北市"), noCity)).as("missing value, even for NE").isFalse();
        assertThat(matches(attributeIn("city", "NOT_IN", List.of("台北市")), noCity)).isFalse();
        assertThat(matches(attribute("age", "LT", 200), noCity)).as("no birth date").isFalse();
        assertThat(matches(attribute("vip_score", "GTE", 0), noCity)).as("no custom value").isFalse();

        assertThat(matches(attribute("member_level", "GTE", "NORMAL"), UserFacts.unknown(9L))).isFalse();
        assertThat(matches(behavior("LOGIN", 7, "COUNT", "EQ", 0), UserFacts.unknown(9L))).isFalse();
    }

    @Test
    void customValuesAreTyped() {
        UserFacts user = new UserFacts(1L, goldTaipei(), Map.of("vip_score", new BigDecimal("80.5"),
                "likes_sport", true), BehaviorStats.EMPTY);
        assertThat(matches(attribute("vip_score", "GT", 80), user)).isTrue();
        assertThat(matches(attribute("vip_score", "EQ", "80.50"), user)).as("numeric equality ignores scale").isTrue();
        assertThat(matches(attribute("likes_sport", "IS_TRUE", null), user)).isTrue();
        assertThat(matches(attribute("likes_sport", "IS_FALSE", null), user)).isFalse();
    }

    @Test
    void behaviorWindowIncludesTodayAndCountsMissingDaysAsZero() {
        BehaviorStats stats = new BehaviorStats()
                .add(BehaviorEventType.CART_ADD, TODAY, 1, null)
                .add(BehaviorEventType.CART_ADD, TODAY.minusDays(6), 2, null)
                .add(BehaviorEventType.CART_ADD, TODAY.minusDays(7), 4, null)
                .add(BehaviorEventType.ORDER_PAID, TODAY.minusDays(29), 1, new BigDecimal("600"))
                .add(BehaviorEventType.ORDER_PAID, TODAY.minusDays(1), 2, new BigDecimal("500.50"));
        UserFacts user = new UserFacts(1L, goldTaipei(), Map.of(), stats);

        assertThat(matches(behavior("CART_ADD", 1, "COUNT", "EQ", 1), user)).as("today only").isTrue();
        assertThat(matches(behavior("CART_ADD", 7, "COUNT", "EQ", 3), user)).as("today and 6 days back").isTrue();
        assertThat(matches(behavior("CART_ADD", 8, "COUNT", "EQ", 7), user)).isTrue();
        assertThat(matches(behavior("ORDER_PAID", 30, "SUM", "GTE", 1100.5), user)).isTrue();
        assertThat(matches(behavior("ORDER_PAID", 29, "SUM", "EQ", 500.5), user)).as("600 is out of the window")
                .isTrue();
        assertThat(matches(behavior("ORDER_PAID", 30, "COUNT", "EQ", 3), user)).isTrue();
        assertThat(matches(behavior("LOGIN", 90, "COUNT", "EQ", 0), user)).as("never logged in").isTrue();
    }

    @Test
    void nestedGroups() {
        // 金卡以上 AND（台北市 OR 新北市）AND 近 30 天有加購但沒有下單 (PRD US-11)
        RawRuleNode tree = and(
                attribute("member_level", "GTE", "GOLD"),
                or(attribute("city", "EQ", "台北市"), attribute("city", "EQ", "新北市")),
                behavior("CART_ADD", 30, "COUNT", "GTE", 1),
                behavior("ORDER_PAID", 30, "COUNT", "EQ", 0));
        BehaviorStats cart = new BehaviorStats().add(BehaviorEventType.CART_ADD, TODAY.minusDays(3), 1, null);

        assertThat(matches(tree, new UserFacts(1L, goldTaipei(), Map.of(), cart))).isTrue();
        assertThat(matches(tree, facts(goldTaipei()))).as("no cart add").isFalse();
        BehaviorStats paid = new BehaviorStats().add(BehaviorEventType.CART_ADD, TODAY, 1, null)
                .add(BehaviorEventType.ORDER_PAID, TODAY, 1, BigDecimal.TEN);
        assertThat(matches(tree, new UserFacts(1L, goldTaipei(), Map.of(), paid))).as("already paid").isFalse();
        UserFacts kaohsiung = new UserFacts(1L, profile(MemberLevel.PLATINUM, "高雄市", null, NOW, 0), Map.of(), cart);
        assertThat(matches(tree, kaohsiung)).isFalse();
    }
}
