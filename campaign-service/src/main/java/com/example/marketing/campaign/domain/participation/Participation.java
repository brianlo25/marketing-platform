package com.example.marketing.campaign.domain.participation;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * A persisted participation (docs/design/02-erd.md section 1.4).
 *
 * @param result       {@code WIN} / {@code MISS}
 * @param grantStatus  {@code NONE} (MISS), {@code PENDING}, {@code GRANTED}
 * @param source       {@code NORMAL}, or {@code RECONCILE} when written by reconciliation
 */
public record Participation(long id, long campaignId, long userId, int seq, LocalDate bizDate,
                            String idempotencyKey, String result, Long prizeId, BigDecimal cost, String grantStatus,
                            String source, String clientIp, String deviceId, Instant participatedAt) {

    public static final String WIN = "WIN";
    public static final String MISS = "MISS";
    public static final String GRANT_NONE = "NONE";
    public static final String GRANT_PENDING = "PENDING";
    public static final String GRANT_GRANTED = "GRANTED";
    public static final String SOURCE_NORMAL = "NORMAL";
    public static final String SOURCE_RECONCILE = "RECONCILE";

    public boolean isWin() {
        return WIN.equals(result);
    }

    /**
     * Builds the record from the deduction journal, the authoritative outcome (ADR-0002).
     */
    public static Participation fromJournal(long campaignId, JournalEntry entry, String source, String clientIp,
                                            String deviceId) {
        boolean win = entry.isWin();
        return new Participation(entry.participationId(), campaignId, entry.userId(), entry.seq(), entry.bizDate(),
                entry.idempotencyKey(), win ? WIN : MISS, win ? entry.prizeId() : null,
                BigDecimal.valueOf(entry.costCents(), 2), win ? GRANT_PENDING : GRANT_NONE, source, clientIp,
                deviceId, entry.participatedAt());
    }
}
