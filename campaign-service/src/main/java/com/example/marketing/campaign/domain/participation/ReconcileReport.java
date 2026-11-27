package com.example.marketing.campaign.domain.participation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Outcome of one reconciliation run (docs/design/02-erd.md section 1.8, PRD 6.4 rule 8).
 *
 * @param status {@code CONSISTENT}, {@code FIXED}, {@code UNDERSOLD}, {@code FAILED}
 */
public record ReconcileReport(long id, long campaignId, String triggerType, Instant windowEnd, int journalChecked,
                              int journalRepaired, int journalReverted, List<PrizeDiff> prizeDiffs,
                              BigDecimal budgetDiff, int userCountFixed, String status, Instant createdAt) {

    public static final String CONSISTENT = "CONSISTENT";
    public static final String FIXED = "FIXED";
    public static final String UNDERSOLD = "UNDERSOLD";

    /**
     * @param redisIssued stock total minus Redis remaining
     * @param dbIssued    WIN participations in the DB
     * @param pending     journal entries not persisted yet
     * @param action      {@code NONE}, {@code REDIS_DECREASED} (Redis had lost deductions) or {@code UNDERSOLD}
     */
    public record PrizeDiff(long prizeId, long redisIssued, long dbIssued, long pending, String action) {
    }
}
