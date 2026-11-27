package com.example.marketing.campaign.domain.participation;

/**
 * Count comparison of the reconciliation (PRD 6.4 rule 8). Expected issued = persisted + pending journal entries.
 * When Redis shows fewer deductions than expected it lost writes and is lowered; when it shows more, the
 * difference is reported as undersold. A correction never makes more stock or budget available.
 */
public final class ReconcilePolicy {

    public static final String NONE = "NONE";
    public static final String REDIS_DECREASED = "REDIS_DECREASED";
    public static final String UNDERSOLD = "UNDERSOLD";

    private ReconcilePolicy() {
    }

    /**
     * @param total          stock total (prize) or budget in cents
     * @param redisRemaining remaining in Redis
     * @param persisted      issued according to the DB
     * @param pending        deducted but not persisted yet (journal)
     */
    public static Decision compare(long total, long redisRemaining, long persisted, long pending) {
        long redisIssued = total - redisRemaining;
        long expected = persisted + pending;
        if (redisIssued < expected) {
            long decrease = Math.min(expected - redisIssued, Math.max(redisRemaining, 0));
            return new Decision(redisIssued, expected, decrease, decrease > 0 ? REDIS_DECREASED : NONE);
        }
        if (redisIssued > expected) {
            return new Decision(redisIssued, expected, 0, UNDERSOLD);
        }
        return new Decision(redisIssued, expected, 0, NONE);
    }

    /**
     * @param decrease how much to lower the Redis remaining value (≥ 0)
     */
    public record Decision(long redisIssued, long expected, long decrease, String action) {
    }
}
