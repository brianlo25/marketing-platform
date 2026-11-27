package com.example.marketing.audience.domain.rule;

import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.audience.domain.tag.Operator;
import com.example.marketing.audience.domain.tag.TagDefinition;
import java.math.BigDecimal;
import java.util.List;

/**
 * Validated rule tree (ADR-0007). Operands are typed: see {@link com.example.marketing.audience.domain.tag.TagValues}.
 */
public sealed interface RuleNode {

    record AndNode(List<RuleNode> children) implements RuleNode {
        public AndNode {
            children = List.copyOf(children);
        }
    }

    record OrNode(List<RuleNode> children) implements RuleNode {
        public OrNode {
            children = List.copyOf(children);
        }
    }

    /**
     * @param operands typed operands: one value, the list of {@code IN}/{@code NOT_IN}, {@code [from, to]} of
     *                 {@code BETWEEN}, the day count ({@link Integer}) of {@code WITHIN_LAST_DAYS}, or empty
     */
    record AttributeCondition(TagDefinition tag, Operator operator, List<Object> operands) implements RuleNode {
        public AttributeCondition {
            operands = List.copyOf(operands);
        }
    }

    /**
     * @param operands one value, or {@code [from, to]} of {@code BETWEEN}
     */
    record BehaviorCondition(BehaviorEventType eventType, int windowDays, Aggregation aggregation,
                             Operator operator, List<BigDecimal> operands) implements RuleNode {
        public BehaviorCondition {
            operands = List.copyOf(operands);
        }
    }

    enum Aggregation {
        COUNT,
        SUM
    }
}
