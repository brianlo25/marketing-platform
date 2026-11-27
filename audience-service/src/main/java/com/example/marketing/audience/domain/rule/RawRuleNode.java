package com.example.marketing.audience.domain.rule;

import java.util.List;

/**
 * Rule tree node as written by the operator (docs/design/03-api.md section 2.3), before validation. Values are
 * plain JSON values: {@link String}, {@link Number} or {@link Boolean}.
 *
 * @param type        {@code AND}, {@code OR}, {@code ATTRIBUTE} or {@code BEHAVIOR}
 * @param children    sub-nodes of a group
 * @param tag         tag code of an attribute condition
 * @param value       single operand
 * @param values      operands of {@code IN}, {@code NOT_IN} and {@code BETWEEN}
 * @param eventType   event type of a behaviour condition
 * @param windowDays  1–90 business days including today
 * @param aggregation {@code COUNT} or {@code SUM}
 */
public record RawRuleNode(String type, List<RawRuleNode> children, String tag, String operator, Object value,
                          List<Object> values, String eventType, Integer windowDays, String aggregation) {

    public static RawRuleNode and(RawRuleNode... children) {
        return new RawRuleNode("AND", List.of(children), null, null, null, null, null, null, null);
    }

    public static RawRuleNode or(RawRuleNode... children) {
        return new RawRuleNode("OR", List.of(children), null, null, null, null, null, null, null);
    }

    public static RawRuleNode attribute(String tag, String operator, Object value) {
        return new RawRuleNode("ATTRIBUTE", null, tag, operator, value, null, null, null, null);
    }

    public static RawRuleNode attributeIn(String tag, String operator, List<Object> values) {
        return new RawRuleNode("ATTRIBUTE", null, tag, operator, null, values, null, null, null);
    }

    public static RawRuleNode behavior(String eventType, int windowDays, String aggregation, String operator,
                                       Object value) {
        return new RawRuleNode("BEHAVIOR", null, null, operator, value, null, eventType, windowDays, aggregation);
    }
}
