package com.example.marketing.audience.domain.tag;

import java.util.EnumSet;
import java.util.Set;

/**
 * Condition operators and the data types they apply to (PRD 6.9.2).
 */
public enum Operator {
    EQ,
    NE,
    IN,
    NOT_IN,
    GT,
    GTE,
    LT,
    LTE,
    BETWEEN,
    IS_TRUE,
    IS_FALSE,
    BEFORE,
    AFTER,
    WITHIN_LAST_DAYS;

    private static final Set<Operator> STRING_OPS = EnumSet.of(EQ, NE, IN, NOT_IN);
    private static final Set<Operator> ORDERED_ENUM_OPS = EnumSet.of(EQ, NE, IN, NOT_IN, GT, GTE, LT, LTE);
    private static final Set<Operator> NUMBER_OPS = EnumSet.of(EQ, NE, GT, GTE, LT, LTE, BETWEEN);
    private static final Set<Operator> BOOLEAN_OPS = EnumSet.of(IS_TRUE, IS_FALSE);
    private static final Set<Operator> DATE_OPS = EnumSet.of(BEFORE, AFTER, BETWEEN, WITHIN_LAST_DAYS);

    /**
     * @param ordered whether an ENUM tag has an order (member level)
     */
    public static Set<Operator> allowedFor(TagDataType type, boolean ordered) {
        return switch (type) {
            case STRING -> STRING_OPS;
            case ENUM -> ordered ? ORDERED_ENUM_OPS : STRING_OPS;
            case NUMBER -> NUMBER_OPS;
            case BOOLEAN -> BOOLEAN_OPS;
            case DATE -> DATE_OPS;
        };
    }

    /** Operators of behaviour conditions, which compare a count or an amount. */
    public static Set<Operator> allowedForBehavior() {
        return NUMBER_OPS;
    }

    public static Operator parse(String value) {
        if (value == null) {
            return null;
        }
        for (Operator operator : values()) {
            if (operator.name().equals(value)) {
                return operator;
            }
        }
        return null;
    }

    public boolean isListOperator() {
        return this == IN || this == NOT_IN;
    }

    public boolean needsNoValue() {
        return this == IS_TRUE || this == IS_FALSE;
    }
}
