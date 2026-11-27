package com.example.marketing.audience.domain.rule;

import com.example.marketing.audience.domain.rule.RuleNode.AndNode;
import com.example.marketing.audience.domain.rule.RuleNode.AttributeCondition;
import com.example.marketing.audience.domain.rule.RuleNode.BehaviorCondition;
import com.example.marketing.audience.domain.rule.RuleNode.OrNode;
import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.audience.domain.tag.Operator;
import com.example.marketing.audience.domain.tag.TagCatalog;
import com.example.marketing.audience.domain.tag.TagCategory;
import com.example.marketing.audience.domain.tag.TagDataType;
import com.example.marketing.audience.domain.tag.TagDefinition;
import com.example.marketing.audience.domain.tag.TagSource;
import com.example.marketing.audience.domain.tag.TagValues;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Validates a {@link RawRuleNode} tree and turns it into a typed {@link RuleNode} tree (PRD 6.9.1, 6.9.2;
 * docs/design/03-api.md section 2.3). All violations are collected, each with its node path.
 */
public final class RuleTreeCompiler {

    public static final int MAX_DEPTH = 5;
    public static final int MAX_LEAVES = 30;
    public static final int MAX_WINDOW_DAYS = 90;
    public static final int MAX_LIST_VALUES = 100;
    /** Upper bound of {@code WITHIN_LAST_DAYS}, about 100 years. */
    public static final int MAX_WITHIN_DAYS = 36_500;
    static final String ROOT = "$";

    private RuleTreeCompiler() {
    }

    /**
     * Validation for a new version: tags must exist and be {@code ACTIVE}.
     *
     * @throws RuleTreeInvalidException when the tree is invalid
     */
    public static CompiledRule compileNew(RawRuleNode root, TagCatalog tags) {
        return compile(root, tags, true);
    }

    /**
     * Compiles a stored (already validated) version; disabled tags are still evaluated.
     */
    public static CompiledRule compileStored(RawRuleNode root, TagCatalog tags) {
        return compile(root, tags, false);
    }

    private static CompiledRule compile(RawRuleNode root, TagCatalog tags, boolean requireActive) {
        Context context = new Context(tags, requireActive);
        RuleNode node = context.node(root, ROOT, 1);
        if (context.leaves > MAX_LEAVES) {
            context.violation(ROOT, "at most " + MAX_LEAVES + " conditions are allowed, found " + context.leaves);
        }
        if (!context.violations.isEmpty()) {
            throw new RuleTreeInvalidException(context.violations);
        }
        return new CompiledRule(node, context.maxDepth, context.leaves,
                new FactNeeds(context.customTags, context.eventTypes, context.maxWindow));
    }

    private static final class Context {

        private final TagCatalog tags;
        private final boolean requireActive;
        private final List<RuleViolation> violations = new ArrayList<>();
        private final Set<String> customTags = new LinkedHashSet<>();
        private final Set<BehaviorEventType> eventTypes = EnumSet.noneOf(BehaviorEventType.class);
        private int leaves;
        private int maxDepth;
        private int maxWindow;

        Context(TagCatalog tags, boolean requireActive) {
            this.tags = tags;
            this.requireActive = requireActive;
        }

        void violation(String path, String message) {
            violations.add(new RuleViolation(path, message));
        }

        RuleNode node(RawRuleNode raw, String path, int depth) {
            maxDepth = Math.max(maxDepth, depth);
            if (raw == null) {
                violation(path, "node is required");
                return null;
            }
            if (depth > MAX_DEPTH) {
                violation(path, "depth exceeds " + MAX_DEPTH);
                return null;
            }
            String type = raw.type() == null ? "" : raw.type();
            return switch (type) {
                case "AND", "OR" -> group(raw, path, depth, type.equals("AND"));
                case "ATTRIBUTE" -> {
                    leaves++;
                    yield attribute(raw, path);
                }
                case "BEHAVIOR" -> {
                    leaves++;
                    yield behavior(raw, path);
                }
                default -> {
                    violation(path, "type must be AND, OR, ATTRIBUTE or BEHAVIOR");
                    yield null;
                }
            };
        }

        private RuleNode group(RawRuleNode raw, String path, int depth, boolean and) {
            if (raw.children() == null || raw.children().isEmpty()) {
                violation(path, raw.type() + " needs at least one child");
                return null;
            }
            List<RuleNode> children = new ArrayList<>();
            for (int i = 0; i < raw.children().size(); i++) {
                String childPath = (ROOT.equals(path) ? "" : path + ".") + "children[" + i + "]";
                children.add(node(raw.children().get(i), childPath, depth + 1));
            }
            if (children.contains(null)) {
                return null;
            }
            return and ? new AndNode(children) : new OrNode(children);
        }

        private RuleNode attribute(RawRuleNode raw, String path) {
            Optional<TagDefinition> found = tags.find(raw.tag());
            if (found.isEmpty()) {
                violation(path, "tag " + raw.tag() + " not found");
                return null;
            }
            TagDefinition tag = found.get();
            if (tag.category() != TagCategory.ATTRIBUTE) {
                violation(path, "tag " + tag.code() + " is a behavior tag; use a BEHAVIOR condition");
                return null;
            }
            if (requireActive && !tag.isActive()) {
                violation(path, "tag " + tag.code() + " is disabled");
                return null;
            }
            Operator operator = Operator.parse(raw.operator());
            if (operator == null || !Operator.allowedFor(tag.dataType(), tag.ordered()).contains(operator)) {
                violation(path, "operator " + raw.operator() + " not allowed for " + tag.dataType());
                return null;
            }
            if (tag.source() == TagSource.CUSTOM) {
                customTags.add(tag.code());
            }
            List<Object> operands = attributeOperands(raw, path, tag, operator);
            return operands == null ? null : new AttributeCondition(tag, operator, operands);
        }

        private List<Object> attributeOperands(RawRuleNode raw, String path, TagDefinition tag, Operator operator) {
            if (operator.needsNoValue()) {
                return List.of();
            }
            if (operator == Operator.WITHIN_LAST_DAYS) {
                Optional<BigDecimal> days = TagValues.number(raw.value());
                if (days.isEmpty() || !isWholeNumberBetween(days.get(), 1, MAX_WITHIN_DAYS)) {
                    violation(path, "WITHIN_LAST_DAYS needs a whole number of days between 1 and " + MAX_WITHIN_DAYS);
                    return null;
                }
                return List.of(days.get().intValueExact());
            }
            if (operator.isListOperator() || operator == Operator.BETWEEN) {
                List<Object> values = raw.values();
                if (values == null || values.isEmpty()) {
                    violation(path, operator + " needs values");
                    return null;
                }
                if (operator == Operator.BETWEEN && values.size() != 2) {
                    violation(path, "BETWEEN needs values [from, to]");
                    return null;
                }
                if (values.size() > MAX_LIST_VALUES) {
                    violation(path, "at most " + MAX_LIST_VALUES + " values are allowed");
                    return null;
                }
                List<Object> typed = new ArrayList<>();
                for (Object value : values) {
                    Optional<Object> converted = TagValues.convert(tag, value);
                    if (converted.isEmpty()) {
                        violation(path, "value " + value + " is not a valid " + describe(tag));
                        return null;
                    }
                    typed.add(converted.get());
                }
                if (operator == Operator.BETWEEN && compare(tag.dataType(), typed.get(0), typed.get(1)) > 0) {
                    violation(path, "BETWEEN needs from <= to");
                    return null;
                }
                return typed;
            }
            Optional<Object> converted = TagValues.convert(tag, raw.value());
            if (converted.isEmpty()) {
                violation(path, "value " + raw.value() + " is not a valid " + describe(tag));
                return null;
            }
            return List.of(converted.get());
        }

        private RuleNode behavior(RawRuleNode raw, String path) {
            Optional<BehaviorEventType> eventType = BehaviorEventType.parse(raw.eventType());
            if (eventType.isEmpty()) {
                violation(path, "eventType " + raw.eventType() + " not found");
                return null;
            }
            Optional<TagDefinition> tag = tags.find(eventType.get().tagCode());
            if (requireActive && (tag.isEmpty() || !tag.get().isActive())) {
                violation(path, "eventType " + raw.eventType() + " is disabled");
                return null;
            }
            Integer window = raw.windowDays();
            if (window == null || window < 1 || window > MAX_WINDOW_DAYS) {
                violation(path, "windowDays must be between 1 and " + MAX_WINDOW_DAYS);
                return null;
            }
            RuleNode.Aggregation aggregation;
            if ("COUNT".equals(raw.aggregation())) {
                aggregation = RuleNode.Aggregation.COUNT;
            } else if ("SUM".equals(raw.aggregation())) {
                aggregation = RuleNode.Aggregation.SUM;
                if (!eventType.get().hasAmount()) {
                    violation(path, "SUM is only available for ORDER_PAID");
                    return null;
                }
            } else {
                violation(path, "aggregation must be COUNT or SUM");
                return null;
            }
            Operator operator = Operator.parse(raw.operator());
            if (operator == null || !Operator.allowedForBehavior().contains(operator)) {
                violation(path, "operator " + raw.operator() + " not allowed for a behavior condition");
                return null;
            }
            List<BigDecimal> operands = new ArrayList<>();
            if (operator == Operator.BETWEEN) {
                if (raw.values() == null || raw.values().size() != 2) {
                    violation(path, "BETWEEN needs values [from, to]");
                    return null;
                }
                for (Object value : raw.values()) {
                    Optional<BigDecimal> number = TagValues.number(value);
                    if (number.isEmpty()) {
                        violation(path, "value " + value + " is not a number");
                        return null;
                    }
                    operands.add(number.get());
                }
                if (operands.get(0).compareTo(operands.get(1)) > 0) {
                    violation(path, "BETWEEN needs from <= to");
                    return null;
                }
            } else {
                Optional<BigDecimal> number = TagValues.number(raw.value());
                if (number.isEmpty()) {
                    violation(path, "value " + raw.value() + " is not a number");
                    return null;
                }
                operands.add(number.get());
            }
            eventTypes.add(eventType.get());
            maxWindow = Math.max(maxWindow, window);
            return new BehaviorCondition(eventType.get(), window, aggregation, operator, operands);
        }

        private static boolean isWholeNumberBetween(BigDecimal value, int min, int max) {
            return value.stripTrailingZeros().scale() <= 0 && value.compareTo(BigDecimal.valueOf(min)) >= 0
                    && value.compareTo(BigDecimal.valueOf(max)) <= 0;
        }

        private static String describe(TagDefinition tag) {
            return tag.dataType() == TagDataType.ENUM ? "option of " + tag.code() + " " + tag.enumValues()
                    : tag.dataType().name();
        }
    }

    @SuppressWarnings("unchecked")
    static int compare(TagDataType type, Object a, Object b) {
        return switch (type) {
            case NUMBER -> ((BigDecimal) a).compareTo((BigDecimal) b);
            case DATE -> ((LocalDate) a).compareTo((LocalDate) b);
            default -> ((Comparable<Object>) a).compareTo(b);
        };
    }
}
