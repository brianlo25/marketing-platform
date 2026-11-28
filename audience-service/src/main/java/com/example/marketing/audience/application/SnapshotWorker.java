package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.audience.domain.audience.Audience;
import com.example.marketing.audience.domain.audience.AudienceRepository;
import com.example.marketing.audience.domain.audience.AudienceVersion;
import com.example.marketing.audience.domain.port.AudienceLockKeys;
import com.example.marketing.audience.domain.rule.CandidateSearch;
import com.example.marketing.audience.domain.rule.CompiledRule;
import com.example.marketing.audience.domain.rule.RuleEvaluator;
import com.example.marketing.audience.domain.rule.UserFacts;
import com.example.marketing.audience.domain.rule.UserFactsLoader;
import com.example.marketing.audience.domain.snapshot.Snapshot;
import com.example.marketing.audience.domain.snapshot.SnapshotPurpose;
import com.example.marketing.audience.domain.snapshot.SnapshotRepository;
import com.example.marketing.audience.domain.snapshot.SnapshotStatus;
import com.example.marketing.common.lock.JobLock;
import com.example.marketing.common.time.BusinessClock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Computes PENDING snapshots (docs/design/01-architecture.md section 3.5; ADR-0007, ADR-0009): candidates come
 * from Elasticsearch (point in time + {@code search_after}, pages of 1,000), their facts are loaded from MySQL and
 * evaluated in memory with the same {@link RuleEvaluator} as dynamic matching, and members are written in batches
 * of 500. If Elasticsearch fails, the partial members are cleared and every user is scanned from MySQL instead
 * (same result, slower). Progress is a heartbeat; a RUNNING snapshot without heartbeat for
 * 5 minutes is reset to PENDING and recomputed from scratch (its partial members are deleted first).
 *
 * <p>Concurrency: the PENDING → RUNNING claim is a conditional update, and each computation holds the
 * snapshot's Redisson lock, so a snapshot is never computed twice at the same time across replicas.
 */
@Component
public class SnapshotWorker {

    static final int PAGE_SIZE = 1000;
    static final int PICK_LIMIT = 10;
    static final int DELETE_BATCH = 5000;
    private static final Logger log = LoggerFactory.getLogger(SnapshotWorker.class);

    private final SnapshotRepository snapshots;
    private final AudienceRepository audiences;
    private final UserFactsLoader factsLoader;
    private final CandidateSearch candidates;
    private final RuleTrees ruleTrees;
    private final JobLock jobLock;
    private final AudienceLockKeys lockKeys;
    private final Clock clock;
    private final int maxSize;
    private final MeterRegistry meterRegistry;

    public SnapshotWorker(SnapshotRepository snapshots, AudienceRepository audiences, UserFactsLoader factsLoader,
                          CandidateSearch candidates, RuleTrees ruleTrees, JobLock jobLock,
                          AudienceLockKeys lockKeys, Clock clock,
                          @Value("${mkt.audience.snapshot.max-size:2000000}") int maxSize,
                          MeterRegistry meterRegistry) {
        this.snapshots = snapshots;
        this.audiences = audiences;
        this.factsLoader = factsLoader;
        this.candidates = candidates;
        this.ruleTrees = ruleTrees;
        this.jobLock = jobLock;
        this.lockKeys = lockKeys;
        this.clock = clock;
        this.maxSize = maxSize;
        this.meterRegistry = meterRegistry;
    }

    /**
     * One scheduler round: reset stale snapshots, then compute pending ones.
     *
     * @return number of snapshots computed by this call
     */
    public int runOnce() {
        jobLock.runExclusive(lockKeys.job(AudienceLockKeys.SNAPSHOT_SCAN_JOB), () -> {
            Instant now = now();
            int reset = snapshots.resetStale(now.minus(Snapshot.STALE_AFTER), now);
            if (reset > 0) {
                log.warn("Reset {} interrupted snapshot(s) to PENDING", reset);
            }
            int failed = snapshots.failStaleImports(now.minus(Snapshot.STALE_AFTER), now, Snapshot.expireAt(now));
            if (failed > 0) {
                log.warn("Marked {} interrupted import snapshot(s) FAILED", failed);
            }
        });
        int computed = 0;
        for (Long id : snapshots.findPendingIds(PICK_LIMIT)) {
            boolean[] ran = {false};
            jobLock.runExclusive(lockKeys.snapshot(id), () -> {
                if (snapshots.claim(id, now())) {
                    ran[0] = true;
                    compute(id);
                }
            });
            if (ran[0]) {
                computed++;
            }
        }
        return computed;
    }

    private void compute(long snapshotId) {
        Snapshot snapshot = snapshots.findById(snapshotId).orElseThrow();
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            Optional<Audience> audience = audiences.findById(snapshot.audienceId());
            if (audience.isEmpty()) {
                fail(snapshotId, "audience deleted");
                return;
            }
            AudienceVersion version = audiences.findVersion(snapshot.audienceId(), snapshot.versionNo())
                    .orElseThrow(() -> new IllegalStateException("version " + snapshot.versionNo() + " missing"));
            CompiledRule rule = ruleTrees.compileStored(version);
            clearMembers(snapshotId);

            Instant evaluatedAt = clock.instant();
            LocalDate today = BusinessClock.bizDate(evaluatedAt);
            Progress progress;
            try {
                progress = fromCandidates(snapshotId, rule, evaluatedAt, today);
            } catch (CandidateSearch.CandidateSearchUnavailableException e) {
                log.warn("Snapshot {}: Elasticsearch unavailable, scanning MySQL instead: {}", snapshotId,
                        e.getMessage());
                meterRegistry.counter("mkt_es_fallback_total", "index", "mkt_user_profile", "operation", "snapshot")
                        .increment();
                clearMembers(snapshotId);
                progress = fromMySql(snapshotId, rule, evaluatedAt, today);
            }
            if (progress == null) {
                return;
            }
            int total = progress.total();
            int scanned = progress.scanned();
            Instant finished = now();
            if (!snapshots.complete(snapshotId, total, scanned, finished, Snapshot.expireAt(finished))) {
                log.warn("Snapshot {} was reset while computing; it will be recomputed", snapshotId);
                return;
            }
            if (snapshot.purpose() == SnapshotPurpose.MANUAL) {
                pointAudienceAt(snapshot.audienceId(), snapshotId);
            }
            log.info("Snapshot {} of audience {} v{} completed: {} of {} users", snapshotId, snapshot.audienceId(),
                    snapshot.versionNo(), total, scanned);
        } catch (RuntimeException e) {
            log.error("Snapshot {} failed", snapshotId, e);
            fail(snapshotId, e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            sample.stop(Timer.builder("mkt_audience_snapshot_seconds").register(meterRegistry));
        }
    }

    /**
     * Candidates from Elasticsearch, evaluated on MySQL facts.
     *
     * @return {@code null} when the snapshot failed (size limit)
     */
    private Progress fromCandidates(long snapshotId, CompiledRule rule, Instant evaluatedAt, LocalDate today) {
        int scanned = 0;
        int total = 0;
        try (CandidateSearch.Scan scan = candidates.open(rule.root(), evaluatedAt)) {
            while (true) {
                List<Long> page = scan.next(PAGE_SIZE);
                if (page.isEmpty()) {
                    break;
                }
                List<Long> members = evaluate(rule, factsLoader.load(page, rule.needs(), today).values(), evaluatedAt);
                total += members.size();
                if (!write(snapshotId, members, total)) {
                    return null;
                }
                scanned += page.size();
                snapshots.progress(snapshotId, scanned, total, now());
            }
        }
        return new Progress(scanned, total);
    }

    /**
     * Every known user from MySQL in user id pages (ADR-0007), used when Elasticsearch is unavailable.
     */
    private Progress fromMySql(long snapshotId, CompiledRule rule, Instant evaluatedAt, LocalDate today) {
        long cursor = 0;
        int scanned = 0;
        int total = 0;
        while (true) {
            List<UserFacts> page = factsLoader.page(cursor, PAGE_SIZE, rule.needs(), null, today);
            if (page.isEmpty()) {
                break;
            }
            List<Long> members = evaluate(rule, page, evaluatedAt);
            total += members.size();
            if (!write(snapshotId, members, total)) {
                return null;
            }
            scanned += page.size();
            cursor = page.get(page.size() - 1).userId();
            snapshots.progress(snapshotId, scanned, total, now());
            if (page.size() < PAGE_SIZE) {
                break;
            }
        }
        return new Progress(scanned, total);
    }

    private static List<Long> evaluate(CompiledRule rule, Collection<UserFacts> facts, Instant evaluatedAt) {
        List<Long> members = new ArrayList<>();
        for (UserFacts user : facts) {
            if (RuleEvaluator.matches(rule.root(), user, evaluatedAt)) {
                members.add(user.userId());
            }
        }
        return members;
    }

    /**
     * @return {@code false} when the size limit is exceeded (the snapshot is failed and cleared)
     */
    private boolean write(long snapshotId, List<Long> members, int total) {
        if (total > maxSize) {
            clearMembers(snapshotId);
            fail(snapshotId, AudienceErrorCode.SNAPSHOT_SIZE_EXCEEDED.name() + ": more than " + maxSize + " members");
            return false;
        }
        snapshots.insertMembers(snapshotId, members);
        return true;
    }

    private record Progress(int scanned, int total) {
    }

    /**
     * Moves {@code latest_snapshot_id} to this snapshot unless a newer one is already there.
     */
    private void pointAudienceAt(long audienceId, long snapshotId) {
        for (int attempt = 0; attempt < 3; attempt++) {
            Optional<Audience> audience = audiences.findById(audienceId);
            if (audience.isEmpty()) {
                return;
            }
            Long latest = audience.get().getLatestSnapshotId();
            if (latest != null && latest > snapshotId) {
                return;
            }
            if (audiences.update(audience.get().snapshotCompleted(snapshotId, now()), audience.get().getVersion())) {
                return;
            }
        }
        log.warn("Could not point audience {} at snapshot {} after retries", audienceId, snapshotId);
    }

    private void clearMembers(long snapshotId) {
        while (snapshots.deleteMembers(snapshotId, DELETE_BATCH) > 0) {
            // deleting in batches keeps each statement short
        }
    }

    private void fail(long snapshotId, String message) {
        Instant now = now();
        snapshots.fail(snapshotId, message, now, Snapshot.expireAt(now));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    /**
     * Status of a snapshot, for tests and diagnostics.
     */
    public Optional<SnapshotStatus> status(long snapshotId) {
        return snapshots.findById(snapshotId).map(Snapshot::status);
    }
}
