package com.example.marketing.campaign.domain.participation;

import com.example.marketing.campaign.domain.model.PlayType;
import java.time.Instant;
import java.time.LocalDate;

/**
 * What a participation attempt asks for, decided before the atomic deduction. The final outcome (seq, prize after
 * a possible lottery downgrade) comes from the deduction and its journal entry.
 *
 * @param candidatePrizeId drawn prize, 0 = MISS
 */
public record ParticipationRequest(long participationId, long campaignId, long userId, PlayType playType,
                                   long candidatePrizeId, long costCents, LocalDate bizDate, String idempotencyKey,
                                   String clientIp, String deviceId, Instant requestedAt) {
}
