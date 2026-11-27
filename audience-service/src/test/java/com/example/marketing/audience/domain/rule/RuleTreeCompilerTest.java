package com.example.marketing.audience.domain.rule;

import static com.example.marketing.audience.domain.rule.RawRuleNode.and;
import static com.example.marketing.audience.domain.rule.RawRuleNode.attribute;
import static com.example.marketing.audience.domain.rule.RawRuleNode.attributeIn;
import static com.example.marketing.audience.domain.rule.RawRuleNode.behavior;
import static com.example.marketing.audience.domain.rule.RawRuleNode.or;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.audience.domain.tag.TagCatalog;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleTreeCompilerTest {

    private final TagCatalog tags = RuleTestTags.catalog();

    private List<RuleViolation> violations(RawRuleNode tree) {
        try {
            RuleTreeCompiler.compileNew(tree, tags);
        } catch (RuleTreeInvalidException e) {
            return e.violations();
        }
        throw new AssertionError("expected the tree to be invalid");
    }

    @Test
    void compilesTheDocumentedExampleAndCollectsTheNeededFacts() {
        // docs/design/03-api.md section 2.3
        RawRuleNode tree = and(
                attribute("member_level", "GTE", "GOLD"),
                or(attributeIn("city", "IN", List.of("台北市", "新北市"))),
                behavior("CART_ADD", 30, "COUNT", "GTE", 1),
                behavior("ORDER_PAID", 30, "COUNT", "EQ", 0),
                attribute("vip_score", "GT", 80));

        CompiledRule rule = RuleTreeCompiler.compileNew(tree, tags);

        assertThat(rule.depth()).isEqualTo(3);
        assertThat(rule.leafCount()).isEqualTo(5);
        assertThat(rule.needs().customTags()).containsExactly("vip_score");
        assertThat(rule.needs().eventTypes()).containsExactlyInAnyOrder(BehaviorEventType.CART_ADD,
                BehaviorEventType.ORDER_PAID);
        assertThat(rule.needs().maxWindowDays()).isEqualTo(30);
    }

    @Test
    void reportsEveryViolationWithItsPath() {
        RawRuleNode tree = and(
                attribute("city", "GT", "台北市"),
                or(attribute("nope", "EQ", "x"), attribute("member_level", "EQ", "DIAMOND")),
                behavior("CART_ADD", 91, "COUNT", "GTE", 1),
                behavior("CART_ADD", 7, "SUM", "GTE", 100));

        assertThat(violations(tree)).containsExactly(
                new RuleViolation("children[0]", "operator GT not allowed for STRING"),
                new RuleViolation("children[1].children[0]", "tag nope not found"),
                new RuleViolation("children[1].children[1]",
                        "value DIAMOND is not a valid option of member_level [NORMAL, SILVER, GOLD, PLATINUM]"),
                new RuleViolation("children[2]", "windowDays must be between 1 and 90"),
                new RuleViolation("children[3]", "SUM is only available for ORDER_PAID"));
    }

    @Test
    void limitsDepthAndConditionCount() {
        RawRuleNode deep = and(and(and(and(attribute("city", "EQ", "x")))));
        assertThat(RuleTreeCompiler.compileNew(deep, tags).depth()).isEqualTo(5);
        RawRuleNode tooDeep = and(and(and(and(and(attribute("city", "EQ", "x"))))));
        assertThat(violations(tooDeep)).extracting(RuleViolation::message).contains("depth exceeds 5");

        List<RawRuleNode> thirty = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            thirty.add(attribute("city", "EQ", "c" + i));
        }
        assertThat(RuleTreeCompiler.compileNew(and(thirty.toArray(RawRuleNode[]::new)), tags).leafCount())
                .isEqualTo(30);
        thirty.add(attribute("city", "EQ", "one more"));
        assertThat(violations(and(thirty.toArray(RawRuleNode[]::new))))
                .containsExactly(new RuleViolation("$", "at most 30 conditions are allowed, found 31"));
    }

    @Test
    void checksGroupsTypesAndOperands() {
        assertThat(violations(new RawRuleNode("AND", List.of(), null, null, null, null, null, null, null)))
                .containsExactly(new RuleViolation("$", "AND needs at least one child"));
        assertThat(violations(new RawRuleNode("NOT", null, null, null, null, null, null, null, null)))
                .containsExactly(new RuleViolation("$", "type must be AND, OR, ATTRIBUTE or BEHAVIOR"));
        assertThat(violations(attributeIn("age", "BETWEEN", List.of(40, 20))))
                .containsExactly(new RuleViolation("$", "BETWEEN needs from <= to"));
        assertThat(violations(attributeIn("age", "BETWEEN", List.of(20))))
                .containsExactly(new RuleViolation("$", "BETWEEN needs values [from, to]"));
        assertThat(violations(attribute("register_date", "WITHIN_LAST_DAYS", 1.5)))
                .extracting(RuleViolation::message).allMatch(m -> m.startsWith("WITHIN_LAST_DAYS needs"));
        assertThat(violations(attribute("register_date", "AFTER", "2026-13-01")))
                .extracting(RuleViolation::message).containsExactly("value 2026-13-01 is not a valid DATE");
        assertThat(violations(attribute("page_view", "GTE", 1)))
                .extracting(RuleViolation::message)
                .containsExactly("tag page_view is a behavior tag; use a BEHAVIOR condition");
        assertThat(violations(behavior("SHARE", 7, "COUNT", "GTE", 1)))
                .extracting(RuleViolation::message).containsExactly("eventType SHARE not found");
        assertThat(violations(behavior("LOGIN", 7, "COUNT", "IN", 1)))
                .extracting(RuleViolation::message)
                .containsExactly("operator IN not allowed for a behavior condition");
        // IS_TRUE needs no value; ordered ENUM supports GT, unordered does not
        RuleTreeCompiler.compileNew(attribute("is_new_customer", "IS_TRUE", null), tags);
        RuleTreeCompiler.compileNew(attribute("member_level", "GT", "SILVER"), tags);
        assertThat(violations(attribute("gender", "GT", "M")))
                .extracting(RuleViolation::message).containsExactly("operator GT not allowed for ENUM");
    }

    @Test
    void disabledTagsCannotBeUsedByNewVersionsButStoredOnesStillCompile() {
        RawRuleNode tree = attribute("old_segment", "EQ", "A");

        assertThat(violations(tree)).extracting(RuleViolation::message).containsExactly("tag old_segment is disabled");
        assertThat(RuleTreeCompiler.compileStored(tree, tags).leafCount()).isEqualTo(1);
    }

    @Test
    void numbersMayArriveAsJsonNumbersOrNumericStrings() {
        // stored trees: Long values are written as strings by the platform JSON module
        CompiledRule rule = RuleTreeCompiler.compileNew(and(attribute("total_order_count", "GTE", "12345678901"),
                behavior("ORDER_PAID", 30, "SUM", "GTE", 99.5)), tags);
        assertThat(rule.leafCount()).isEqualTo(2);
    }
}
