package com.example.marketing.reach.domain.message;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Task report (PRD RCH-011, 8.1). Rates: delivery = delivered / sent; open, click and conversion = / delivered;
 * frequency cap = FREQ_CAPPED / dispatched. Conversions are filled from M5.
 */
public record TaskReport(Long taskId, int targetCount, long dispatched, long pending, long deferred, long sent,
                         long delivered, long failed, long opened, long clicked, Map<SkipReason, Long> skipped,
                         long conversions, BigDecimal conversionAmount, Rates rates, Instant asOf) {

    private static final int SCALE = 4;

    public static TaskReport of(long taskId, int targetCount, List<StatusCount> rows, long conversions,
                                BigDecimal conversionAmount, Instant asOf) {
        long dispatched = 0;
        long pending = 0;
        long deferred = 0;
        long failed = 0;
        long sent = 0;
        long delivered = 0;
        long opened = 0;
        long clicked = 0;
        Map<SkipReason, Long> skipped = new EnumMap<>(SkipReason.class);
        for (SkipReason reason : SkipReason.values()) {
            skipped.put(reason, 0L);
        }
        for (StatusCount row : rows) {
            dispatched += row.count();
            sent += row.sent();
            delivered += row.delivered();
            opened += row.opened();
            clicked += row.clicked();
            switch (row.status()) {
                case PENDING -> pending += row.count();
                case DEFERRED -> deferred += row.count();
                case FAILED -> failed += row.count();
                case SKIPPED -> {
                    if (row.skipReason() != null) {
                        skipped.merge(row.skipReason(), row.count(), Long::sum);
                    }
                }
                default -> {
                    // SENT to CLICKED are counted from the timestamps above
                }
            }
        }
        Rates rates = new Rates(rate(delivered, sent), rate(opened, delivered), rate(clicked, delivered),
                rate(conversions, delivered), rate(skipped.get(SkipReason.FREQ_CAPPED), dispatched));
        return new TaskReport(taskId, targetCount, dispatched, pending, deferred, sent, delivered, failed, opened,
                clicked, skipped, conversions, conversionAmount, rates, asOf);
    }

    public static BigDecimal rate(long numerator, long denominator) {
        if (denominator == 0) {
            return BigDecimal.ZERO.setScale(SCALE);
        }
        return BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator), SCALE, RoundingMode.HALF_UP);
    }

    public record Rates(BigDecimal deliveryRate, BigDecimal openRate, BigDecimal ctr, BigDecimal conversionRate,
                        BigDecimal freqCapRate) {
    }
}
