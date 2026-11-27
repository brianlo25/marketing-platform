package com.example.marketing.audience.infrastructure.es;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.json.JsonData;
import com.example.marketing.audience.domain.profile.EligibilityRules;
import com.example.marketing.audience.domain.rule.BuiltinTags;
import com.example.marketing.audience.domain.rule.RuleNode;
import com.example.marketing.audience.domain.rule.RuleNode.AndNode;
import com.example.marketing.audience.domain.rule.RuleNode.AttributeCondition;
import com.example.marketing.audience.domain.rule.RuleNode.BehaviorCondition;
import com.example.marketing.audience.domain.rule.RuleNode.OrNode;
import com.example.marketing.audience.domain.tag.Operator;
import com.example.marketing.audience.domain.tag.TagDefinition;
import com.example.marketing.audience.domain.tag.TagSource;
import com.example.marketing.common.time.BusinessClock;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;
import org.springframework.stereotype.Component;

/**
 * Translates a rule tree into an Elasticsearch candidate query on {@code mkt_user_profile} (ADR-0009,
 * docs/design/06-es-index.md section 1.3). The result always matches a superset of the users that
 * {@code RuleEvaluator} accepts on the same data; {@link Translation#exact()} tells when it matches exactly them.
 *
 * <p>Missing values never match (as in the evaluator), so {@code NE} / {@code NOT_IN} also require the field.
 * Behaviour thresholds cannot be summed inside a query: conditions that need at least one event become "has the
 * event in the window", conditions that can hold with no event become {@code match_all}; "at least once" and
 * "never" are exact.
 */
@Component
public class EsRuleQueryTranslator {

    static final String TAGS = "tags";
    static final String BEHAVIORS = "behaviors";

    public Translation translate(RuleNode rule, Instant now) {
        return node(rule, now, BusinessClock.bizDate(now));
    }

    private Translation node(RuleNode node, Instant now, LocalDate today) {
        if (node instanceof AndNode and) {
            List<Translation> children = and.children().stream().map(c -> node(c, now, today)).toList();
            List<Query> queries = children.stream().map(Translation::query).toList();
            return new Translation(Query.of(q -> q.bool(b -> b.filter(queries))), allExact(children));
        }
        if (node instanceof OrNode or) {
            List<Translation> children = or.children().stream().map(c -> node(c, now, today)).toList();
            List<Query> queries = children.stream().map(Translation::query).toList();
            return new Translation(Query.of(q -> q.bool(b -> b.should(queries).minimumShouldMatch("1"))),
                    allExact(children));
        }
        if (node instanceof AttributeCondition condition) {
            return new Translation(attribute(condition, now, today), true);
        }
        return behavior((BehaviorCondition) node, today);
    }

    // ------------------------------------------------------------------ attributes (always exact)

    private Query attribute(AttributeCondition condition, Instant now, LocalDate today) {
        TagDefinition tag = condition.tag();
        if (tag.source() == TagSource.CUSTOM) {
            return customTag(condition, today);
        }
        return switch (tag.code()) {
            case BuiltinTags.MEMBER_LEVEL -> keyword("memberLevel", condition);
            case BuiltinTags.GENDER -> keyword("gender", condition);
            case BuiltinTags.CITY -> keyword("city", condition);
            case BuiltinTags.AGE -> age(condition, today);
            case BuiltinTags.REGISTER_DATE -> date("registerDate", condition, today);
            case BuiltinTags.IS_NEW_CUSTOMER -> newCustomer(condition, now);
            case BuiltinTags.TOTAL_ORDER_COUNT -> number("totalOrderCount", condition);
            default -> none();
        };
    }

    /** STRING and ENUM; ordered ENUM comparisons become the set of values that satisfy them. */
    private Query keyword(String field, AttributeCondition condition) {
        TagDefinition tag = condition.tag();
        List<Object> operands = condition.operands();
        return switch (condition.operator()) {
            case EQ -> terms(field, List.of((String) operands.get(0)));
            case IN -> terms(field, strings(operands));
            case NE -> existsNot(field, terms(field, List.of((String) operands.get(0))));
            case NOT_IN -> existsNot(field, terms(field, strings(operands)));
            case GT -> orderedEnum(field, tag, (String) operands.get(0), c -> c > 0);
            case GTE -> orderedEnum(field, tag, (String) operands.get(0), c -> c >= 0);
            case LT -> orderedEnum(field, tag, (String) operands.get(0), c -> c < 0);
            case LTE -> orderedEnum(field, tag, (String) operands.get(0), c -> c <= 0);
            default -> throw unsupported(condition);
        };
    }

    private Query orderedEnum(String field, TagDefinition tag, String operand, IntPredicate accept) {
        int pivot = tag.enumIndex(operand);
        List<String> allowed = new ArrayList<>();
        for (String value : tag.enumValues()) {
            if (accept.test(Integer.compare(tag.enumIndex(value), pivot))) {
                allowed.add(value);
            }
        }
        return allowed.isEmpty() ? none() : terms(field, allowed);
    }

    private Query number(String field, AttributeCondition condition) {
        List<Object> operands = condition.operands();
        BigDecimal first = (BigDecimal) operands.get(0);
        return switch (condition.operator()) {
            case EQ -> range(field, first, true, first, true);
            case NE -> existsNot(field, range(field, first, true, first, true));
            case GT -> range(field, first, false, null, false);
            case GTE -> range(field, first, true, null, false);
            case LT -> range(field, null, false, first, false);
            case LTE -> range(field, null, false, first, true);
            case BETWEEN -> range(field, first, true, (BigDecimal) operands.get(1), true);
            default -> throw unsupported(condition);
        };
    }

    /** DATE tags: BEFORE / AFTER / BETWEEN / WITHIN_LAST_DAYS on a {@code yyyy-MM-dd} field. */
    private Query date(String field, AttributeCondition condition, LocalDate today) {
        List<Object> operands = condition.operands();
        return switch (condition.operator()) {
            case BEFORE -> dateRange(field, null, (LocalDate) operands.get(0), false);
            case AFTER -> Query.of(q -> q.range(r -> r.field(field).gt(JsonData.of(operands.get(0).toString()))));
            case BETWEEN -> dateRange(field, (LocalDate) operands.get(0), (LocalDate) operands.get(1), true);
            case WITHIN_LAST_DAYS -> dateRange(field, today.minusDays((Integer) operands.get(0) - 1L), today, true);
            default -> throw unsupported(condition);
        };
    }

    /**
     * Age in whole years at today (Asia/Taipei), as {@code Period.between(birthDate, today).getYears()}:
     * {@code age >= n} ⇔ {@code birthDate <= today - n years}. Birth dates in the future have no age.
     */
    private Query age(AttributeCondition condition, LocalDate today) {
        List<Object> operands = condition.operands();
        BigDecimal first = (BigDecimal) operands.get(0);
        Query known = dateRange("birthDate", null, today, true);
        Query condition1 = switch (condition.operator()) {
            case EQ -> isInteger(first) ? ageBetween(first.intValueExact(), first.intValueExact(), today) : none();
            case NE -> isInteger(first)
                    ? Query.of(q -> q.bool(b -> b.mustNot(ageBetween(first.intValueExact(), first.intValueExact(),
                    today)))) : all();
            case GT -> ageAtLeast(first.setScale(0, RoundingMode.FLOOR).intValue() + 1, today);
            case GTE -> ageAtLeast(first.setScale(0, RoundingMode.CEILING).intValue(), today);
            case LT -> ageAtMost(first.setScale(0, RoundingMode.CEILING).intValue() - 1, today);
            case LTE -> ageAtMost(first.setScale(0, RoundingMode.FLOOR).intValue(), today);
            case BETWEEN -> ageBetween(first.setScale(0, RoundingMode.CEILING).intValue(),
                    ((BigDecimal) operands.get(1)).setScale(0, RoundingMode.FLOOR).intValue(), today);
            default -> throw unsupported(condition);
        };
        return Query.of(q -> q.bool(b -> b.filter(known, condition1)));
    }

    private Query ageAtLeast(int years, LocalDate today) {
        if (years <= 0) {
            return all();
        }
        return dateRange("birthDate", null, today.minusYears(clampYears(years)), true);
    }

    private Query ageAtMost(int years, LocalDate today) {
        if (years < 0) {
            return none();
        }
        // age <= n  ⇔  not (age >= n + 1)  ⇔  birthDate > today - (n + 1) years
        LocalDate bound = today.minusYears(clampYears(years + 1));
        return Query.of(q -> q.range(r -> r.field("birthDate").gt(JsonData.of(bound.toString()))));
    }

    private Query ageBetween(int from, int to, LocalDate today) {
        if (from > to) {
            return none();
        }
        Query lower = ageAtLeast(from, today);
        Query upper = ageAtMost(to, today);
        return Query.of(q -> q.bool(b -> b.filter(lower, upper)));
    }

    /** {@code EligibilityRules.isNewCustomer}: no paid order and registered within the window. */
    private Query newCustomer(AttributeCondition condition, Instant now) {
        String since = now.minus(EligibilityRules.NEW_CUSTOMER_WINDOW).toString();
        Query isNew = Query.of(q -> q.bool(b -> b
                .filter(f -> f.range(r -> r.field("registerAt").gte(JsonData.of(since))))
                .filter(f -> f.term(t -> t.field("totalOrderCount").value(0)))));
        return switch (condition.operator()) {
            case IS_TRUE -> isNew;
            case IS_FALSE -> existsNot("registerAt", isNew);
            default -> throw unsupported(condition);
        };
    }

    /** Custom tags live in the {@code tags} nested documents, one per tag of the user. */
    private Query customTag(AttributeCondition condition, LocalDate today) {
        TagDefinition tag = condition.tag();
        String field = switch (tag.dataType()) {
            case STRING, ENUM -> TAGS + ".str";
            case NUMBER -> TAGS + ".num";
            case BOOLEAN -> TAGS + ".bool";
            case DATE -> TAGS + ".date";
        };
        Query value = switch (tag.dataType()) {
            case STRING, ENUM -> keyword(field, condition);
            case NUMBER -> number(field, condition);
            case BOOLEAN -> Query.of(q -> q.term(t -> t.field(field)
                    .value(condition.operator() == Operator.IS_TRUE)));
            case DATE -> date(field, condition, today);
        };
        Query code = Query.of(q -> q.term(t -> t.field(TAGS + ".code").value(tag.code())));
        return Query.of(q -> q.nested(n -> n.path(TAGS).query(inner -> inner.bool(b -> b.filter(code, value)))));
    }

    // ------------------------------------------------------------------ behaviour (exact only for >= 1 / = 0)

    private Translation behavior(BehaviorCondition condition, LocalDate today) {
        LocalDate from = today.minusDays(condition.windowDays() - 1L);
        Query hasEvent = Query.of(q -> q.nested(n -> n.path(BEHAVIORS).query(inner -> inner.bool(b -> b
                .filter(f -> f.term(t -> t.field(BEHAVIORS + ".type").value(condition.eventType().name())))
                .filter(f -> f.range(r -> r.field(BEHAVIORS + ".date").gte(JsonData.of(from.toString()))
                        .lte(JsonData.of(today.toString()))))))));
        boolean holdsWithoutEvents = holds(condition, BigDecimal.ZERO);
        boolean count = condition.aggregation() == RuleNode.Aggregation.COUNT;
        if (!holdsWithoutEvents) {
            // every match has at least one event in the window
            return new Translation(hasEvent, count && holdsForEveryPositiveCount(condition));
        }
        if (count && holdsForNoPositiveCount(condition)) {
            return new Translation(Query.of(q -> q.bool(b -> b.mustNot(hasEvent))), true);
        }
        return new Translation(all(), false);
    }

    /** Whether the condition holds for every count from 1 upward (checked on the values that decide it). */
    private static boolean holdsForEveryPositiveCount(BehaviorCondition condition) {
        return switch (condition.operator()) {
            case GT -> condition.operands().get(0).compareTo(BigDecimal.ONE) < 0;
            case GTE -> condition.operands().get(0).compareTo(BigDecimal.ONE) <= 0;
            case NE -> condition.operands().get(0).signum() == 0;
            default -> false;
        };
    }

    /** Whether the condition fails for every count from 1 upward. */
    private static boolean holdsForNoPositiveCount(BehaviorCondition condition) {
        return switch (condition.operator()) {
            case EQ -> condition.operands().get(0).signum() == 0;
            case LT -> condition.operands().get(0).compareTo(BigDecimal.ONE) <= 0;
            case LTE -> condition.operands().get(0).compareTo(BigDecimal.ONE) < 0;
            case BETWEEN -> condition.operands().get(1).compareTo(BigDecimal.ONE) < 0;
            default -> false;
        };
    }

    /** The evaluator's comparison, applied to {@code actual}. */
    static boolean holds(BehaviorCondition condition, BigDecimal actual) {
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

    // ------------------------------------------------------------------ helpers

    private static Query terms(String field, List<String> values) {
        List<FieldValue> fieldValues = values.stream().map(FieldValue::of).toList();
        return Query.of(q -> q.terms(t -> t.field(field).terms(v -> v.value(fieldValues))));
    }

    private static Query existsNot(String field, Query excluded) {
        return Query.of(q -> q.bool(b -> b.filter(f -> f.exists(e -> e.field(field))).mustNot(excluded)));
    }

    private static Query range(String field, BigDecimal from, boolean fromInclusive, BigDecimal to,
                               boolean toInclusive) {
        return Query.of(q -> q.range(r -> {
            r.field(field);
            if (from != null) {
                if (fromInclusive) {
                    r.gte(JsonData.of(from));
                } else {
                    r.gt(JsonData.of(from));
                }
            }
            if (to != null) {
                if (toInclusive) {
                    r.lte(JsonData.of(to));
                } else {
                    r.lt(JsonData.of(to));
                }
            }
            return r;
        }));
    }

    private static Query dateRange(String field, LocalDate from, LocalDate to, boolean toInclusive) {
        return Query.of(q -> q.range(r -> {
            r.field(field);
            if (from != null) {
                r.gte(JsonData.of(from.toString()));
            }
            if (to != null) {
                if (toInclusive) {
                    r.lte(JsonData.of(to.toString()));
                } else {
                    r.lt(JsonData.of(to.toString()));
                }
            }
            return r;
        }));
    }

    private static List<String> strings(List<Object> operands) {
        return operands.stream().map(String.class::cast).toList();
    }

    private static boolean isInteger(BigDecimal value) {
        return value.stripTrailingZeros().scale() <= 0;
    }

    private static int clampYears(int years) {
        return Math.min(years, 200);
    }

    private static boolean allExact(List<Translation> children) {
        return children.stream().allMatch(Translation::exact);
    }

    static Query all() {
        return Query.of(q -> q.matchAll(m -> m));
    }

    static Query none() {
        return Query.of(q -> q.matchNone(m -> m));
    }

    private static IllegalStateException unsupported(AttributeCondition condition) {
        return new IllegalStateException("Operator " + condition.operator() + " is not valid for tag "
                + condition.tag().code() + " (" + condition.tag().dataType() + ")");
    }

    /**
     * @param exact the query matches exactly the users the rule accepts (on the same data)
     */
    public record Translation(Query query, boolean exact) {
    }
}
