package com.example.marketing.campaign.application;

import com.example.marketing.campaign.application.participation.ReconcileService;
import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import com.example.marketing.campaign.domain.model.StatusChange;
import com.example.marketing.campaign.domain.port.AudienceReferencePort;
import com.example.marketing.campaign.domain.port.CampaignCache;
import com.example.marketing.campaign.domain.port.CampaignEventPublisher;
import com.example.marketing.campaign.domain.port.CampaignJobLockKeys;
import com.example.marketing.campaign.domain.port.CampaignRepository;
import com.example.marketing.campaign.domain.port.CampaignRepository.IdStatus;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.lock.JobLock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scheduled campaign lifecycle (PRD CMP-006, CMP-008, 6.1), run every minute under a cluster-wide lock:
 * <ol>
 *   <li>preheat check for PUBLISHED campaigns starting within 10 minutes (rebuild when missing or failed);</li>
 *   <li>PUBLISHED → RUNNING once the start time is reached and the preheat succeeded;</li>
 *   <li>RUNNING → ENDED once the end time is reached;</li>
 *   <li>re-sync Redis {@code meta.status} from the DB (compensates failed updates, e.g. after going offline).</li>
 * </ol>
 * Transitions use conditional updates, so a concurrent admin action or another replica wins cleanly.
 * Participation itself checks start/end times precisely and does not depend on when this job runs.
 */
@Service
public class CampaignLifecycleJob {

    public static final String LOCK_NAME = "status-job";
    static final Duration PREHEAT_LEAD_TIME = Duration.ofMinutes(10);
    static final Duration STATUS_SYNC_AFTER_FINISH = Duration.ofHours(1);
    private static final int BATCH = 500;
    private static final Logger log = LoggerFactory.getLogger(CampaignLifecycleJob.class);

    private final CampaignRepository repository;
    private final CampaignCache cache;
    private final CampaignEventPublisher eventPublisher;
    private final AudienceReferencePort audienceReferences;
    private final CampaignPreheater preheater;
    private final IdGenerator idGenerator;
    private final JobLock jobLock;
    private final String lockKey;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ReconcileService reconcile;

    public CampaignLifecycleJob(CampaignRepository repository, CampaignCache cache,
                                CampaignEventPublisher eventPublisher, AudienceReferencePort audienceReferences,
                                CampaignPreheater preheater, IdGenerator idGenerator, JobLock jobLock,
                                CampaignJobLockKeys lockKeys, TransactionTemplate tx, Clock clock,
                                ReconcileService reconcile) {
        this.repository = repository;
        this.cache = cache;
        this.eventPublisher = eventPublisher;
        this.audienceReferences = audienceReferences;
        this.preheater = preheater;
        this.idGenerator = idGenerator;
        this.jobLock = jobLock;
        this.lockKey = lockKeys.lockKey(LOCK_NAME);
        this.tx = tx;
        this.clock = clock;
        this.reconcile = reconcile;
    }

    /**
     * @return whether this replica held the lock and ran the job
     */
    public boolean runOnce() {
        return jobLock.runExclusive(lockKey, this::runLocked);
    }

    private void runLocked() {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        for (long id : repository.findIdsByStatusStartingBefore(CampaignStatus.PUBLISHED,
                now.plus(PREHEAT_LEAD_TIME), BATCH)) {
            safely(id, "preheat check", () -> ensurePreheated(id));
        }
        for (long id : repository.findIdsByStatusStartingBefore(CampaignStatus.PUBLISHED, now, BATCH)) {
            safely(id, "start", () -> systemTransition(id, now, c -> c.isStartDue(now) ? c.start(now) : null));
        }
        for (long id : repository.findIdsByStatusEndingBefore(CampaignStatus.RUNNING, now, BATCH)) {
            safely(id, "end", () -> systemTransition(id, now, c -> c.isEndDue(now) ? c.end(now) : null));
        }
        for (IdStatus row : repository.findStatusesForSync(now.minus(STATUS_SYNC_AFTER_FINISH), BATCH * 2)) {
            safely(row.id(), "status sync", () -> cache.updateStatus(row.id(), row.status()));
        }
    }

    private void ensurePreheated(long id) {
        repository.findById(id).ifPresent(campaign -> {
            if (campaign.getPreheatStatus() != PreheatStatus.DONE || !cache.isPreheated(campaign)) {
                preheater.preheat(campaign);
            }
        });
    }

    /**
     * @param operation returns the change to apply, or {@code null} when the campaign is not due
     */
    private void systemTransition(long id, Instant now, Function<Campaign, StatusChange> operation) {
        Campaign campaign = repository.findById(id).orElse(null);
        if (campaign == null) {
            return;
        }
        CampaignStatus expectedStatus = campaign.getStatus();
        int expectedVersion = campaign.getVersion();
        StatusChange change = operation.apply(campaign);
        if (change == null) {
            return;
        }
        Boolean applied = tx.execute(status -> {
            if (!repository.updateLifecycle(campaign, expectedStatus, expectedVersion)) {
                return false;
            }
            repository.appendStatusLog(idGenerator.nextId(), change);
            eventPublisher.statusChanged(change);
            return true;
        });
        if (!Boolean.TRUE.equals(applied)) {
            log.info("Campaign {} changed concurrently; skipped {}", id, change.action());
            return;
        }
        log.info("Campaign {} {} → {} at {}", id, change.from(), change.to(), now);
        cache.updateStatus(id, change.to());
        if (change.to().isTerminal() && campaign.getAudienceId() != null) {
            audienceReferences.release(campaign.getAudienceId(), id);
        }
        if (change.to() == CampaignStatus.ENDED) {
            // final reconciliation when the campaign ends (PRD 6.1, 6.4 rule 8)
            safely(id, "final reconciliation", () -> reconcile.reconcile(id, ReconcileService.TRIGGER_CAMPAIGN_END));
        }
    }

    private static void safely(long id, String step, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            log.error("Campaign {} {} failed", id, step, e);
        }
    }
}
