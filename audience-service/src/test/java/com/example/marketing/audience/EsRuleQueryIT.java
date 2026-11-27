package com.example.marketing.audience;

import static com.example.marketing.audience.domain.rule.RawRuleNode.and;
import static com.example.marketing.audience.domain.rule.RawRuleNode.attribute;
import static com.example.marketing.audience.domain.rule.RawRuleNode.attributeIn;
import static com.example.marketing.audience.domain.rule.RawRuleNode.behavior;
import static com.example.marketing.audience.domain.rule.RawRuleNode.or;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.audience.application.RuleTrees;
import com.example.marketing.audience.domain.rule.CandidateSearch;
import com.example.marketing.audience.domain.rule.CompiledRule;
import com.example.marketing.audience.domain.rule.RawRuleNode;
import com.example.marketing.audience.domain.rule.RuleEvaluator;
import com.example.marketing.audience.domain.rule.UserFacts;
import com.example.marketing.audience.domain.rule.UserFactsLoader;
import com.example.marketing.audience.infrastructure.es.EsRuleQueryTranslator;
import com.example.marketing.audience.support.Api;
import com.example.marketing.audience.support.Api.Response;
import com.example.marketing.audience.support.IntegrationTestBase;
import com.example.marketing.audience.support.TestUsers;
import com.example.marketing.audience.support.TestUsers.Profile;
import com.example.marketing.common.time.BusinessClock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Rule tree → Elasticsearch query (PRD AUD-015, ADR-0009), run against a real index: for every operator and for
 * nested AND / OR, the candidates contain every user {@code RuleEvaluator} accepts on the MySQL data, and an exact
 * translation returns exactly those users.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EsRuleQueryIT extends IntegrationTestBase {

    static final int USERS = 240;

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RuleTrees ruleTrees;
    @Autowired
    private UserFactsLoader factsLoader;
    @Autowired
    private CandidateSearch candidates;
    @Autowired
    private EsRuleQueryTranslator translator;

    private long base;
    private String cityA;
    private String cityB;
    private String tier;
    private String score;
    private String vip;
    private String joined;
    private String nick;
    private final List<Long> ids = new ArrayList<>();

    @BeforeAll
    void createUsers() {
        Api api = new Api(rest);
        String suffix = UUID.randomUUID().toString().substring(0, 8).replace("-", "");
        cityA = "甲市-" + suffix;
        cityB = "乙市-" + suffix;
        tier = "tier_" + suffix;
        score = "score_" + suffix;
        vip = "vip_" + suffix;
        joined = "joined_" + suffix;
        nick = "nick_" + suffix;
        createTag(api, tier, "ENUM", List.of("BRONZE", "SILVER", "GOLD"), true);
        createTag(api, score, "NUMBER", null, false);
        createTag(api, vip, "BOOLEAN", null, false);
        createTag(api, joined, "DATE", null, false);
        createTag(api, nick, "STRING", null, false);

        base = TestUsers.newRange();
        Instant now = Instant.now();
        LocalDate today = BusinessClock.bizDate(now);
        String[] levels = {"NORMAL", "SILVER", "GOLD", "PLATINUM"};
        List<Profile> profiles = new ArrayList<>();
        Map<String, List<Map<String, Object>>> values = new HashMap<>();
        for (int i = 0; i < USERS; i++) {
            long id = base + i;
            ids.add(id);
            String city = switch (i % 5) {
                case 0, 1 -> cityA;
                case 2, 3 -> cityB;
                default -> null;
            };
            LocalDate birth;
            if (i % 7 == 0) {
                birth = null;
            } else if (i % 7 == 1) {
                birth = today.plusYears(1);
            } else if (i % 11 == 0) {
                birth = LocalDate.of(2000, 2, 29);
            } else {
                // around the birthday: the day before, the day itself and the day after
                birth = today.minusYears(18 + i % 40).plusDays(i % 3 - 1);
            }
            Instant registerAt = i % 6 == 0 ? now.minus(Duration.ofDays(3)) : now.minus(Duration.ofDays(40 + i));
            profiles.add(new Profile(id, levels[i % 4], city, birth, registerAt, i % 4 == 0 ? 0 : i % 4));
            if (i % 8 != 0) {
                value(values, tier, id, List.of("BRONZE", "SILVER", "GOLD").get(i % 3));
            }
            if (i % 2 == 0) {
                value(values, score, id, i * 1.5);
            }
            if (i % 3 != 2) {
                value(values, vip, id, i % 3 == 0);
            }
            if (i % 4 != 3) {
                value(values, joined, id, today.minusDays(i % 60).toString());
            }
            if (i % 5 != 4) {
                value(values, nick, id, "n" + i % 4);
            }
        }
        TestUsers.insertProfiles(jdbc, profiles);
        values.forEach((code, rows) -> {
            Response written = api.admin(HttpMethod.PUT, "/api/v1/admin/tags/" + code + "/values", "ADMIN", rows);
            assertThat(written.status()).as(written.toString()).isEqualTo(200);
        });
        for (int i = 0; i < USERS; i++) {
            long id = base + i;
            if (i % 3 == 0) {
                insertDay(id, "CART_ADD", today, 1, null);
            } else if (i % 3 == 1) {
                insertDay(id, "CART_ADD", today.minusDays(10), 2, null);
            }
            if (i % 5 == 0) {
                insertDay(id, "ORDER_PAID", today.minusDays(1), 1, "1500.00");
            } else if (i % 5 == 2) {
                insertDay(id, "ORDER_PAID", today.minusDays(40), 2, "200.00");
            }
        }
        indexUsers(ids);
    }

    @Test
    void attributeConditionsAreTranslatedExactly() {
        verify("level EQ", attribute("member_level", "EQ", "GOLD"), true);
        verify("level GTE", attribute("member_level", "GTE", "GOLD"), true);
        verify("level LT", attribute("member_level", "LT", "SILVER"), true);
        verify("level NOT_IN", attributeIn("member_level", "NOT_IN", List.of("NORMAL", "PLATINUM")), true);
        verify("city IN", attributeIn("city", "IN", List.of(cityA, cityB)), true);
        verify("city NE (missing city never matches)", and(attribute("city", "NE", cityA), anyLevel()), true);
        verify("age GTE", attribute("age", "GTE", 30), true);
        verify("age GT fraction", attribute("age", "GT", 30.5), true);
        verify("age LT", attribute("age", "LT", 25), true);
        verify("age LTE", attribute("age", "LTE", 40), true);
        verify("age EQ", attribute("age", "EQ", 35), true);
        verify("age NE", attribute("age", "NE", 35), true);
        verify("age BETWEEN", attributeIn("age", "BETWEEN", List.of(20, 30)), true);
        verify("register date WITHIN", attribute("register_date", "WITHIN_LAST_DAYS", 7), true);
        verify("register date BEFORE", attribute("register_date", "BEFORE",
                BusinessClock.bizDate(Instant.now()).minusDays(100).toString()), true);
        verify("new customer", attribute("is_new_customer", "IS_TRUE", null), true);
        verify("not new customer", attribute("is_new_customer", "IS_FALSE", null), true);
        verify("order count", attributeIn("total_order_count", "BETWEEN", List.of(1, 2)), true);
        verify("custom ordered enum GTE", attribute(tier, "GTE", "SILVER"), true);
        verify("custom enum NOT_IN", attributeIn(tier, "NOT_IN", List.of("GOLD")), true);
        verify("custom number GT", attribute(score, "GT", 100), true);
        verify("custom number NE", attribute(score, "NE", 0), true);
        verify("custom boolean", attribute(vip, "IS_TRUE", null), true);
        verify("custom boolean false", attribute(vip, "IS_FALSE", null), true);
        verify("custom date WITHIN", attribute(joined, "WITHIN_LAST_DAYS", 10), true);
        verify("custom date BETWEEN", attributeIn(joined, "BETWEEN", List.of(
                BusinessClock.bizDate(Instant.now()).minusDays(30).toString(),
                BusinessClock.bizDate(Instant.now()).minusDays(20).toString())), true);
        verify("custom string NE", attribute(nick, "NE", "n1"), true);
    }

    @Test
    void behaviourConditionsAreExactForAtLeastOnceAndNever() {
        verify("cart at least once", behavior("CART_ADD", 7, "COUNT", "GTE", 1), true);
        verify("cart more than zero", behavior("CART_ADD", 30, "COUNT", "GT", 0), true);
        verify("no order in 30 days", behavior("ORDER_PAID", 30, "COUNT", "EQ", 0), true);
        verify("no order: LT 1", behavior("ORDER_PAID", 30, "COUNT", "LT", 1), true);
        verify("cart twice (relaxed)", behavior("CART_ADD", 30, "COUNT", "GTE", 2), false);
        verify("order amount (relaxed)", behavior("ORDER_PAID", 30, "SUM", "GTE", 1000), false);
        verify("at most one cart (match_all)", behavior("CART_ADD", 30, "COUNT", "LTE", 1), false);
        verify("window excludes old orders", behavior("ORDER_PAID", 7, "COUNT", "GTE", 1), true);
    }

    @Test
    void nestedGroupsKeepTheSupersetProperty() {
        verify("demo audience A", and(behavior("CART_ADD", 7, "COUNT", "GTE", 1),
                behavior("ORDER_PAID", 30, "COUNT", "EQ", 0)), true);
        verify("or of exact", or(attribute("member_level", "EQ", "PLATINUM"), attribute(vip, "IS_TRUE", null)),
                true);
        verify("mixed", and(attributeIn("city", "IN", List.of(cityA)),
                or(behavior("CART_ADD", 30, "COUNT", "GTE", 2), attribute("age", "LT", 30)),
                or(attribute(tier, "EQ", "GOLD"), behavior("ORDER_PAID", 30, "SUM", "LT", 100))), false);
        verify("deep", and(or(and(attribute("member_level", "GTE", "SILVER"), attribute(score, "LTE", 200)),
                attribute("is_new_customer", "IS_TRUE", null)), attribute("register_date", "WITHIN_LAST_DAYS", 365)),
                true);
    }

    private void verify(String name, RawRuleNode raw, boolean expectedExact) {
        CompiledRule rule = ruleTrees.compileNew(raw);
        Instant now = Instant.now();
        LocalDate today = BusinessClock.bizDate(now);
        Set<Long> expected = factsLoader.load(ids, rule.needs(), today).values().stream()
                .filter(f -> RuleEvaluator.matches(rule.root(), f, now)).map(UserFacts::userId)
                .collect(Collectors.toSet());
        Set<Long> found = new HashSet<>();
        try (CandidateSearch.Scan scan = candidates.open(rule.root(), now)) {
            List<Long> page;
            while (!(page = scan.next(1000)).isEmpty()) {
                page.stream().filter(id -> id >= base && id < base + USERS).forEach(found::add);
            }
        }
        boolean exact = translator.translate(rule.root(), now).exact();
        assertThat(exact).as(name + ": exact translation").isEqualTo(expectedExact);
        assertThat(found).as(name + ": candidates contain every match").containsAll(expected);
        if (exact) {
            assertThat(found).as(name + ": exact translation returns only matches").isEqualTo(expected);
        }
    }

    private final java.util.concurrent.atomic.AtomicLong behaviorIds = new java.util.concurrent.atomic.AtomicLong();

    /** Like {@code TestUsers.insertBehavior}, with ids that never collide between neighbouring users. */
    private void insertDay(long userId, String eventType, LocalDate bizDate, int count, String amount) {
        java.sql.Timestamp now = java.sql.Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO user_behavior_daily (id, user_id, event_type, biz_date, event_count, amount_sum, "
                        + "created_at, updated_at, version) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)",
                base + 50_000_000L + behaviorIds.incrementAndGet(), userId, eventType, java.sql.Date.valueOf(bizDate),
                count, amount == null ? "0" : amount, now, now);
    }

    private static RawRuleNode anyLevel() {
        return attributeIn("member_level", "IN", List.of("NORMAL", "SILVER", "GOLD", "PLATINUM"));
    }

    private static void createTag(Api api, String code, String type, List<String> options, boolean ordered) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("name", code);
        body.put("dataType", type);
        body.put("ordered", ordered);
        if (options != null) {
            body.put("enumValues", options);
        }
        Response created = api.admin(HttpMethod.POST, "/api/v1/admin/tags", "ADMIN", body);
        assertThat(created.status()).as(created.toString()).isEqualTo(200);
    }

    private static void value(Map<String, List<Map<String, Object>>> values, String code, long userId, Object value) {
        values.computeIfAbsent(code, c -> new ArrayList<>()).add(Map.of("userId", Long.toString(userId),
                "value", value));
    }
}
