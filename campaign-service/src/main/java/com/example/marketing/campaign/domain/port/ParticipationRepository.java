package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.participation.Participation;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Persistence of participations (docs/design/02-erd.md section 1.4).
 */
public interface ParticipationRepository {

    /**
     * @return {@link InsertResult#INSERTED}, {@link InsertResult#ALREADY_EXISTS} (same id: a redelivery) or
     *         {@link InsertResult#CONFLICT} (another participation holds the same seq or idempotency key)
     */
    InsertResult insert(Participation participation);

    Optional<Participation> findById(long id);

    boolean markGranted(long id, Instant now);

    List<Participation> search(ParticipationSearch search, int offset, int limit);

    int count(ParticipationSearch search);

    /**
     * App cursor pagination: newest first, ids below {@code beforeId}.
     */
    List<Participation> findByUser(long userId, Long campaignId, Long beforeId, int limit);

    /**
     * WIN counts per prize.
     */
    Map<Long, Long> countIssuedByPrize(long campaignId);

    /**
     * Total cost in cents.
     */
    long sumCostCents(long campaignId);

    /**
     * @return {@code [participants, participations, wins]} of the campaign
     */
    long[] countSummary(long campaignId);

    /**
     * Participation count per user, for users who participated in {@code [from, to)}.
     */
    Map<Long, Integer> countByUserActiveBetween(long campaignId, Instant from, Instant to);

    Map<Long, Integer> countByUser(long campaignId);

    enum InsertResult {
        INSERTED,
        ALREADY_EXISTS,
        CONFLICT
    }

    record ParticipationSearch(long campaignId, Long userId, String result, Instant from, Instant to) {
    }
}
