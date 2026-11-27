package com.example.marketing.audience.domain.rule;

import com.example.marketing.audience.domain.profile.EligibilityRules;
import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.rule.RuleNode.AndNode;
import com.example.marketing.audience.domain.rule.RuleNode.AttributeCondition;
import com.example.marketing.audience.domain.rule.RuleNode.BehaviorCondition;
import com.example.marketing.audience.domain.rule.RuleNode.OrNode;
import com.example.marketing.audience.domain.tag.TagDataType;
import com.example.marketing.audience.domain.tag.TagDefinition;
import com.example.marketing.audience.domain.tag.TagSource;
import com.example.marketing.common.time.BusinessClock;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.List;

/**
 * Evaluates a rule tree for one user; the single implementation behind dynamic matching, snapshots and estimates
 * (ADR-0007), so all three always agree.
 *
 * <p>Rules:
 * <ul>
 *   <li>An unknown user (no profile) never matches (PRD 6.9.6 rule 3).</li>
 *   <li>A condition on a missing attribute value (e.g. no birth date, no custom value) is false for every
 *       operator, including {@code NE} and {@code NOT_IN}.</li>
 *   <li>Behaviour windows are the last N business days including today (Asia/Taipei); days without data count
 *       as 0, so {@code COUNT EQ 0} expresses "did not".</li>
 * </ul>
 */
public final class RuleEvaluator {

    private RuleEvaluator() {
    }

    /**
     * @param now current time; {@code today} is its Asia/Taipei date
     */
    public static boolean matches(RuleNode rule, UserFacts facts, Instant now) {
        if (facts.profile() == null) {
            return false;
        }
        return evaluate(rule, facts, now, BusinessClock.bizDate(now));
    }

    private static boolean evaluate(RuleNode node, UserFacts facts, Instant now, LocalDate today) {
        if (node instanceof AndNode and) {
            return and.children().stream().allMatch(c -> evaluate(c, facts, now, today));
        }
        if (node instanceof OrNode or) {
            return or.children().stream().anyMatch(c -> evaluate(c, facts, now, today));
        }
        if (node instanceof AttributeCondition condition) {
            return attribute(condition, facts, now, today);
        }
        return behavior((BehaviorCondition) node, facts, today);
    }

    private static boolean attribute(AttributeCondition condition, UserFacts facts, Instant now, LocalDate today) {
        TagDefinition tag = condition.tag();
        Object value = attributeValue(tag, facts, now, today);
        if (value == null) {
            return false;
        }
        List<Object> operands = condition.operands();
        return switch (condition.operator()) {
            case EQ -> compare(tag, value, operands.get(0)) == 0;
            case NE -> compare(tag, value, operands.get(0)) != 0;
            case IN -> operands.stream().anyMatch(o -> compare(tag, value, o) == 0);
            case NOT_IN -> operands.stream().noneMatch(o -> compare(tag, value, o) == 0);
            case GT, AFTER -> compare(tag, value, operands.get(0)) > 0;
            case GTE -> compare(tag, value, operands.get(0)) >= 0;
            case LT, BEFORE -> compare(tag, value, operands.get(0)) < 0;
            case LTE -> compare(tag, value, operands.get(0)) <= 0;
            case BETWEEN -> compare(tag, value, operands.get(0)) >= 0 && compare(tag, value, operands.get(1)) <= 0;
            case IS_TRUE -> Boolean.TRUE.equals(value);
            case IS_FALSE -> Boolean.FALSE.equals(value);
            case WITHIN_LAST_DAYS -> {
                LocalDate date = (LocalDate) value;
                LocalDate from = today.minusDays((Integer) operands.get(0) - 1L);
                yield !date.isBefore(from) && !date.isAfter(today);
            }
        };
    }

    private static boolean behavior(BehaviorCondition condition, UserFacts facts, LocalDate today) {
        LocalDate from = today.minusDays(condition.windowDays() - 1L);
        BigDecimal actual = switch (condition.aggregation()) {
            case COUNT -> BigDecimal.valueOf(facts.behavior().count(condition.eventType(), from, today));
            case SUM -> facts.behavior().amount(condition.eventType(), from, today);
        };
        List<BigDecimal> operands = condition.operands();
        int first = actual.compareTo(operands.get(0));
        return switch (condition.operator()) {
            case EQ -> first == 0;
            case NE -> first != 0;
            case GT -> first > 0;
            case GTE -> first >= 0;
            case LT -> first < 0;
            case LTE -> first <= 0;
            case BETWEEN -> first >= 0 && actual.compareTo(operands.get(1)) <= 0;
            default -> throw new IllegalStateException("Operator not valid for behavior: " + condition.operator());
        };
    }

    /**
     * @return the typed value of an attribute tag, or {@code null} when missing
     */
    public static Object attributeValue(TagDefinition tag, UserFacts facts, Instant now, LocalDate today) {
        if (tag.source() == TagSource.CUSTOM) {
            return facts.customValues().get(tag.code());
        }
        UserProfile profile = facts.profile();
        return switch (tag.code()) {
            case BuiltinTags.MEMBER_LEVEL -> profile.memberLevel() == null ? null : profile.memberLevel().name();
            case BuiltinTags.GENDER -> profile.gender();
            case BuiltinTags.AGE -> profile.birthDate() == null || profile.birthDate().isAfter(today) ? null
                    : BigDecimal.valueOf(Period.between(profile.birthDate(), today).getYears());
            case BuiltinTags.CITY -> profile.city();
            case BuiltinTags.REGISTER_DATE -> profile.registerAt() == null ? null
                    : BusinessClock.bizDate(profile.registerAt());
            case BuiltinTags.IS_NEW_CUSTOMER -> profile.registerAt() == null ? null
                    : EligibilityRules.isNewCustomer(profile, now);
            case BuiltinTags.TOTAL_ORDER_COUNT -> BigDecimal.valueOf(profile.totalOrderCount());
            default -> null;
        };
    }

    private static int compare(TagDefinition tag, Object value, Object operand) {
        if (tag.dataType() == TagDataType.ENUM && tag.ordered()) {
            return Integer.compare(tag.enumIndex((String) value), tag.enumIndex((String) operand));
        }
        if (tag.dataType() == TagDataType.ENUM || tag.dataType() == TagDataType.STRING) {
            return value.equals(operand) ? 0 : ((String) value).compareTo((String) operand) < 0 ? -1 : 1;
        }
        return RuleTreeCompiler.compare(tag.dataType(), value, operand);
    }
}
