package com.example.marketing.campaign.application.participation;

import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.participation.JournalEntry;
import com.example.marketing.campaign.domain.participation.Participation;
import com.example.marketing.campaign.domain.participation.ReconcilePolicy;
import com.example.marketing.campaign.domain.participation.ReconcilePolicy.Decision;
import com.example.marketing.campaign.domain.participation.ReconcileReport;
import com.example.marketing.campaign.domain.participation.ReconcileReport.PrizeDiff;
import com.example.marketing.campaign.domain.port.CampaignJobLockKeys;
import com.example.marketing.campaign.domain.port.CampaignRepository;
import com.example.marketing.campaign.domain.port.CampaignRepository.IdStatus;
import com.example.marketing.campaign.domain.port.ParticipationCache;
import com.example.marketing.campaign.domain.port.ParticipationRepository;
import com.example.marketing.campaign.domain.port.ParticipationRepository.InsertResult;
import com.example.marketing.campaign.domain.port.ReconcileReportRepository;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.lock.JobLock;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Redis ↔ DB reconciliation (PRD CMP-305, 6.4 rule 8; docs/design/01-architecture.md section 3.4), every 5 minutes,
 * when a campaign ends, and on demand:
 * <ol>
 *   <li>journal entries older than 2 minutes without a DB record are written ({@code source = RECONCILE}); if the
 *       write conflicts with an existing record the deduction is reverted in Redis (undersold, never oversold);</li>
 *   <li>issued stock and used budget are compared: Redis showing fewer deductions than DB + pending lost writes
 *       and is lowered; Redis showing more is reported as undersold;</li>
 *   <li>per-user counts of users active since the last run are raised to the DB value;</li>
 *   <li>the DB issued counts are written back and a report is stored.</li>
 * </ol>
 */
@Service
public class ReconcileService {

    public static final String LOCK_NAME = "reconcile-job";
    public static final String TRIGGER_SCHEDULED = "SCHEDULED";
    public static final String TRIGGER_CAMPAIGN_END = "CAMPAIGN_END";
    public static final String TRIGGER_MANUAL = "MANUAL";
    /** Deductions younger than this are still being persisted normally. */
    static final Duration SETTLE_TIME = Duration.ofMinutes(2);
    static final Duration FINISHED_WINDOW = Duration.ofHours(1);
    private static final int BATCH = 500;
    private static final int MAX_BATCHES = 200;
    private static final Logger log = LoggerFactory.getLogger(ReconcileService.class);

    private final CampaignRepository campaigns;
    private final ParticipationRepository participations;
    private final ReconcileReportRepository reports;
    private final ParticipationCache cache;
    private final ParticipationPersister persister;
    private final JobLock jobLock;
    private final CampaignJobLockKeys lockKeys;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final MeterRegistry meterRegistry;

    public ReconcileService(CampaignRepository campaigns, ParticipationRepository participations,
                            ReconcileReportRepository reports, ParticipationCache cache,
                            ParticipationPersister persister, JobLock jobLock, CampaignJobLockKeys lockKeys,
                            IdGenerator idGenerator, Clock clock, MeterRegistry meterRegistry) {
        this.campaigns = campaigns;
        this.participations = participations;
        this.reports = reports;
        this.cache = cache;
        this.persister = persister;
        this.jobLock = jobLock;
        this.lockKeys = lockKeys;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.meterRegistry = meterRegistry;
    }

    /**
     * Scheduled run over every campaign that can still take or settle participations.
     */
    public boolean runScheduled() {
        return jobLock.runExclusive(lockKeys.lockKey(LOCK_NAME), () -> {
            Instant since = clock.instant().minus(FINISHED_WINDOW);
            for (IdStatus row : campaigns.findStatusesForSync(since, 1000)) {
                try {
                    reconcile(row.id(), TRIGGER_SCHEDULED);
                } catch (RuntimeException e) {
                    log.error("Reconciliation of campaign {} failed", row.id(), e);
                }
            }
        });
    }

    /**
     * Reconciles one campaign under its own lock (manual and scheduled runs exclude each other).
     *
     * @return the report, or empty when the campaign is not preheated (nothing to compare)
     * @throws BizException {@code IDEMPOTENT_REQUEST_PROCESSING} when a run for the campaign is in progress
     */
    public Optional<ReconcileReport> reconcile(long campaignId, String trigger) {
        Campaign campaign = campaigns.findById(campaignId)
                .orElseThrow(() -> new BizException(CampaignErrorCode.CAMPAIGN_NOT_FOUND));
        AtomicReference<ReconcileReport> report = new AtomicReference<>();
        boolean ran = jobLock.runExclusive(lockKeys.reconcileLockKey(campaignId),
                () -> report.set(run(campaign, trigger)));
        if (!ran) {
            throw new BizException(CommonErrorCode.IDEMPOTENT_REQUEST_PROCESSING,
                    "Reconciliation of campaign " + campaignId + " is already running");
        }
        return Optional.ofNullable(report.get());
    }

    private ReconcileReport run(Campaign campaign, String trigger) {
        long campaignId = campaign.getId();
        if (cache.snapshot(campaignId).isEmpty()) {
            log.info("Campaign {} is not preheated; reconciliation skipped", campaignId);
            return null;
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Instant windowEnd = now.minus(SETTLE_TIME);

        // 1. settle old journal entries
        int checked = 0;
        int repaired = 0;
        int reverted = 0;
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            List<JournalEntry> entries = cache.journalBefore(campaignId, windowEnd, BATCH);
            for (JournalEntry entry : entries) {
                checked++;
                InsertResult result = persister.persist(campaignId, entry, Participation.SOURCE_RECONCILE, null,
                        null);
                if (result == InsertResult.INSERTED) {
                    repaired++;
                } else if (result == InsertResult.CONFLICT && cache.revert(campaignId, entry)) {
                    reverted++;
                }
            }
            if (entries.size() < BATCH) {
                break;
            }
        }

        // 2. stock and budget
        List<JournalEntry> pending = cache.pendingJournal(campaignId);
        Map<Long, Long> issued = participations.countIssuedByPrize(campaignId);
        Map<Long, Long> pendingByPrize = pending.stream().filter(JournalEntry::isWin)
                .collect(Collectors.groupingBy(JournalEntry::prizeId, Collectors.counting()));
        List<PrizeDiff> diffs = new ArrayList<>();
        boolean lowered = false;
        boolean undersold = reverted > 0;
        for (Prize prize : campaign.getPrizes()) {
            long remaining = cache.remainingStock(campaignId, prize.getId());
            if (remaining < 0) {
                continue;
            }
            Decision decision = ReconcilePolicy.compare(prize.getStockTotal(), remaining,
                    issued.getOrDefault(prize.getId(), 0L), pendingByPrize.getOrDefault(prize.getId(), 0L));
            if (decision.decrease() > 0) {
                cache.decreaseStock(campaignId, prize.getId(), decision.decrease());
                lowered = true;
            }
            undersold |= ReconcilePolicy.UNDERSOLD.equals(decision.action());
            diffs.add(new PrizeDiff(prize.getId(), decision.redisIssued(), issued.getOrDefault(prize.getId(), 0L),
                    pendingByPrize.getOrDefault(prize.getId(), 0L), decision.action()));
        }
        BigDecimal budgetDiff = BigDecimal.ZERO;
        Long remainingBudget = campaign.getBudgetAmount() == null ? null : cache.remainingBudgetCents(campaignId);
        if (remainingBudget != null) {
            long pendingCost = pending.stream().mapToLong(JournalEntry::costCents).sum();
            Decision decision = ReconcilePolicy.compare(campaign.getBudgetAmount().movePointRight(2).longValueExact(),
                    remainingBudget, participations.sumCostCents(campaignId), pendingCost);
            if (decision.decrease() > 0) {
                cache.decreaseBudget(campaignId, decision.decrease());
                lowered = true;
            }
            undersold |= ReconcilePolicy.UNDERSOLD.equals(decision.action());
            budgetDiff = BigDecimal.valueOf(decision.expected() - decision.redisIssued(), 2);
        }

        // 3. per-user counts of users active since the previous run
        Instant from = reports.lastWindowEnd(campaignId).orElse(campaign.getStartAt());
        Map<Long, Long> pendingByUser = pending.stream()
                .collect(Collectors.groupingBy(JournalEntry::userId, Collectors.counting()));
        int usersFixed = 0;
        for (Map.Entry<Long, Integer> user : participations.countByUserActiveBetween(campaignId, from, windowEnd)
                .entrySet()) {
            int expected = user.getValue() + pendingByUser.getOrDefault(user.getKey(), 0L).intValue();
            if (cache.raiseUserTotal(campaignId, user.getKey(), expected)) {
                usersFixed++;
            }
        }

        // 4. write back and report
        campaigns.updateIssuedCounts(campaignId, issued, now);
        String status = undersold ? ReconcileReport.UNDERSOLD
                : lowered || usersFixed > 0 || repaired > 0 ? ReconcileReport.FIXED : ReconcileReport.CONSISTENT;
        ReconcileReport report = new ReconcileReport(idGenerator.nextId(), campaignId, trigger, windowEnd, checked,
                repaired, reverted, diffs, budgetDiff, usersFixed, status, now);
        reports.insert(report);
        count(campaignId, "JOURNAL_REPAIRED", repaired);
        count(campaignId, "REVERTED", reverted);
        count(campaignId, "COUNT_FIXED", (lowered ? 1 : 0) + usersFixed);
        if (!ReconcileReport.CONSISTENT.equals(status)) {
            log.warn("Campaign {} reconciliation {}: repaired {}, reverted {}, users fixed {}, prizes {}",
                    campaignId, status, repaired, reverted, usersFixed, diffs);
        }
        return report;
    }

    private void count(long campaignId, String type, int amount) {
        if (amount > 0) {
            meterRegistry.counter("mkt_reconcile_diff_total", "campaign", Long.toString(campaignId), "type", type)
                    .increment(amount);
        }
    }
}
