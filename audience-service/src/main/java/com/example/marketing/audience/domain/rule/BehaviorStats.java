package com.example.marketing.audience.domain.rule;

import com.example.marketing.audience.domain.tag.BehaviorEventType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Daily behaviour counts and amounts of one user (rows of {@code user_behavior_daily}). Days without a row count
 * as zero.
 */
public final class BehaviorStats {

    public static final BehaviorStats EMPTY = new BehaviorStats();

    private final Map<BehaviorEventType, NavigableMap<LocalDate, Daily>> byType =
            new EnumMap<>(BehaviorEventType.class);

    public BehaviorStats add(BehaviorEventType type, LocalDate bizDate, long count, BigDecimal amount) {
        if (this == EMPTY) {
            throw new IllegalStateException("EMPTY is immutable");
        }
        byType.computeIfAbsent(type, t -> new TreeMap<>())
                .merge(bizDate, new Daily(count, amount == null ? BigDecimal.ZERO : amount), Daily::plus);
        return this;
    }

    /**
     * @return event count within {@code [from, to]}
     */
    public long count(BehaviorEventType type, LocalDate from, LocalDate to) {
        return range(type, from, to).values().stream().mapToLong(Daily::count).sum();
    }

    /**
     * @return amount sum within {@code [from, to]}
     */
    public BigDecimal amount(BehaviorEventType type, LocalDate from, LocalDate to) {
        return range(type, from, to).values().stream().map(Daily::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Visits every stored day (event type, business day, count, amount), in type and date order.
     */
    public void forEachDay(DayVisitor visitor) {
        byType.forEach((type, days) -> days.forEach((date, daily) ->
                visitor.visit(type, date, daily.count(), daily.amount())));
    }

    @FunctionalInterface
    public interface DayVisitor {
        void visit(BehaviorEventType type, LocalDate date, long count, BigDecimal amount);
    }

    private NavigableMap<LocalDate, Daily> range(BehaviorEventType type, LocalDate from, LocalDate to) {
        NavigableMap<LocalDate, Daily> days = byType.get(type);
        return days == null ? new TreeMap<>() : days.subMap(from, true, to, true);
    }

    record Daily(long count, BigDecimal amount) {
        Daily plus(Daily other) {
            return new Daily(count + other.count, amount.add(other.amount));
        }
    }
}
