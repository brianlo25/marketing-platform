package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignAction;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import com.example.marketing.campaign.domain.model.StatusChange;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence of campaigns, prizes and status history. Updates are conditional (expected status and version), so
 * concurrent operators and scheduler replicas cannot apply the same transition twice.
 */
public interface CampaignRepository {

    /**
     * @return the campaign with its prizes; deleted campaigns are not returned
     */
    Optional<Campaign> findById(long id);

    void insert(Campaign campaign);

    /**
     * Replaces the content and prizes of a draft.
     *
     * @return {@code false} if the campaign is no longer a DRAFT with {@code expectedVersion}
     */
    boolean updateDraft(Campaign campaign, int expectedVersion);

    /**
     * Writes the lifecycle columns (status, submit/review, audience lock, offline) and the prizes' unit costs.
     * Preheat columns are only written by {@link #updatePreheatStatus}.
     *
     * @return {@code false} if status or version changed meanwhile
     */
    boolean updateLifecycle(Campaign campaign, CampaignStatus expectedStatus, int expectedVersion);

    boolean markDeleted(Campaign campaign, int expectedVersion);

    /**
     * Technical update without a version bump, so it never conflicts with operators: only applied while the
     * campaign is still PUBLISHED or RUNNING.
     */
    boolean updatePreheatStatus(long id, PreheatStatus status, Instant preheatedAt, Instant now);

    CampaignPage search(CampaignSearch search, int offset, int limit);

    /**
     * Writes back the DB issued count per prize (reconciliation; not real-time).
     */
    void updateIssuedCounts(long campaignId, java.util.Map<Long, Long> issuedByPrize, Instant now);

    /**
     * Running-campaign stock increase (PRD CMP-011): raises {@code stock_total} and bumps the campaign version.
     *
     * @return {@code false} if the campaign changed meanwhile
     */
    boolean increaseStock(long campaignId, long prizeId, int delta, int expectedVersion, Instant now);

    /**
     * Running-campaign end time extension (PRD CMP-012); bumps the campaign version.
     */
    boolean extendEnd(long campaignId, Instant endAt, int expectedVersion, Instant now);

    /**
     * Ids of campaigns in {@code status} whose start time is at or before {@code startBefore}.
     */
    List<Long> findIdsByStatusStartingBefore(CampaignStatus status, Instant startBefore, int limit);

    /**
     * Ids of campaigns in {@code status} whose end time is at or before {@code endBefore}.
     */
    List<Long> findIdsByStatusEndingBefore(CampaignStatus status, Instant endBefore, int limit);

    /**
     * Ids whose Redis status should follow the DB: PUBLISHED / RUNNING, and ENDED / OFFLINE changed since
     * {@code finishedSince}.
     */
    List<IdStatus> findStatusesForSync(Instant finishedSince, int limit);

    void appendStatusLog(long logId, StatusChange change);

    List<StatusLogEntry> findStatusLogs(long campaignId);

    Optional<CampaignAction> findLastAction(long campaignId);

    record CampaignPage(List<Campaign> items, int total) {
    }

    record StatusLogEntry(long id, StatusChange change) {
    }

    record IdStatus(long id, CampaignStatus status) {
    }
}
