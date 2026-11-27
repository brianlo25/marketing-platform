package com.example.marketing.campaign.domain.participation;

import java.time.Instant;
import java.time.LocalDate;

/**
 * One deduction recorded by {@code participate.lua} in the campaign journal: the authoritative outcome of a
 * participation until it is persisted (ADR-0002). Format: {@code userId|prizeId|seq|costCents|bizDate|ts|idemKey|playType}.
 *
 * @param prizeId 0 = MISS
 */
public record JournalEntry(long participationId, long userId, long prizeId, int seq, long costCents,
                           LocalDate bizDate, Instant participatedAt, String idempotencyKey, String playType) {

    public boolean isWin() {
        return prizeId != 0;
    }

    public static JournalEntry parse(long participationId, String value) {
        String[] parts = value.split("\\|");
        if (parts.length != 8) {
            throw new IllegalArgumentException("Malformed journal entry " + participationId + ": " + value);
        }
        return new JournalEntry(participationId, Long.parseLong(parts[0]), Long.parseLong(parts[1]),
                Integer.parseInt(parts[2]), Long.parseLong(parts[3]), LocalDate.parse(parts[4]),
                Instant.ofEpochMilli(Long.parseLong(parts[5])), parts[6], parts[7]);
    }
}
