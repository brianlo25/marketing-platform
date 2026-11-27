package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.participation.BlacklistEntry;
import com.example.marketing.campaign.domain.participation.BlacklistEntry.BlacklistType;
import com.example.marketing.campaign.domain.participation.CampaignSnapshot;
import com.example.marketing.campaign.domain.participation.Deduction;
import com.example.marketing.campaign.domain.participation.JournalEntry;
import com.example.marketing.campaign.domain.participation.ParticipationRequest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Redis state of the participation path (docs/design/05-redis-keys.md section 1).
 */
public interface ParticipationCache {

    Optional<CampaignSnapshot> snapshot(long campaignId);

    /**
     * Claims an {@code Idempotency-Key} for a short processing window.
     *
     * @return empty when claimed; otherwise the stored value ({@link #PROCESSING} or a stored outcome)
     */
    Optional<String> claimIdempotency(long userId, String key);

    /**
     * Keeps a final outcome for 24 hours (PRD CMP-404).
     */
    void storeIdempotency(long userId, String key, String value);

    void releaseIdempotency(long userId, String key);

    boolean isBlacklisted(BlacklistType type, String value, Instant now);

    /**
     * Fixed one-second window counter per user and campaign.
     *
     * @return requests in the current second including this one
     */
    long countRequest(long campaignId, long userId, long epochSecond);

    MutexClaim claimMutex(String group, long userId, long campaignId);

    /**
     * Releases the mutex only if this campaign holds it.
     */
    void releaseMutex(String group, long userId, long campaignId);

    /**
     * @return remaining stock, or -1 if the key does not exist
     */
    long remainingStock(long campaignId, long prizeId);

    /**
     * @return remaining budget in cents, or {@code null} if the key does not exist
     */
    Long remainingBudgetCents(long campaignId);

    int userTotal(long campaignId, long userId);

    int userDaily(long campaignId, long userId, LocalDate bizDate);

    /**
     * Runs the atomic check + deduction ({@code participate.lua}).
     */
    Deduction deduct(ParticipationRequest request);

    Optional<JournalEntry> journal(long campaignId, long participationId);

    /**
     * Journal entries recorded before {@code before} (oldest first).
     */
    List<JournalEntry> journalBefore(long campaignId, Instant before, int limit);

    /**
     * All journal entries not yet persisted.
     */
    List<JournalEntry> pendingJournal(long campaignId);

    void removeJournal(long campaignId, long participationId);

    /**
     * Gives back what a journal entry deducted and removes it ({@code revert.lua}).
     *
     * @return {@code false} if the entry was already gone
     */
    boolean revert(long campaignId, JournalEntry entry);

    /**
     * @return new remaining stock, or -1 if the campaign is not preheated
     */
    long increaseStock(long campaignId, long prizeId, int delta);

    /**
     * Reconciliation fix: lowers remaining stock (never raises it). No-op when the key does not exist.
     */
    void decreaseStock(long campaignId, long prizeId, long amount);

    void decreaseBudget(long campaignId, long cents);

    /**
     * Reconciliation fix: raises the user's total count to at least {@code count}.
     */
    boolean raiseUserTotal(long campaignId, long userId, int count);

    /**
     * Loads per-user totals when rebuilding a preheat; existing fields are kept.
     */
    void loadUserTotals(long campaignId, Map<Long, Integer> totals, Instant expireAt);

    /**
     * Moves {@code endAt} and the expiry of every campaign key ({@code extend.lua}).
     */
    void extend(long campaignId, List<Long> prizeIds, Instant endAt, Instant expireAt);

    /**
     * Replaces the blacklist set of one type with the active entries.
     */
    void replaceBlacklist(BlacklistType type, List<BlacklistEntry> active);

    String PROCESSING = "PROCESSING";

    enum MutexClaim {
        /** Claimed by this request; release it if the participation does not win. */
        CLAIMED,
        /** This campaign already holds it (an earlier win in the same campaign). */
        HELD_BY_THIS_CAMPAIGN,
        /** Another campaign of the group holds it. */
        TAKEN
    }
}
