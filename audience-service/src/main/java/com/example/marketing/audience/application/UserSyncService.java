package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.audience.domain.port.AudienceLockKeys;
import com.example.marketing.audience.domain.port.ProfileChangeNotifier;
import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.profile.UserProfileReader;
import com.example.marketing.audience.domain.profile.UserProfileRepository;
import com.example.marketing.audience.domain.sync.UserSource;
import com.example.marketing.audience.domain.sync.UserSyncJob;
import com.example.marketing.audience.domain.sync.UserSyncJobRepository;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.lock.JobLock;
import com.example.marketing.common.security.AdminPrincipal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Full user sync from the member system (PRD AUD-002 full part). One job at a time; the job pages through
 * mock-service by user id and upserts each profile with the same out-of-order guard as the events
 * ({@code source_updated_at}), so running it while events flow is safe. The cursor is saved after every page, so
 * a job interrupted by a restart resumes from there.
 */
@Service
public class UserSyncService {

    static final int PAGE_SIZE = 500;
    static final int PAGE_ATTEMPTS = 3;
    static final Duration STALE_AFTER = Duration.ofMinutes(5);
    private static final Logger log = LoggerFactory.getLogger(UserSyncService.class);

    private final UserSyncJobRepository jobs;
    private final UserSource source;
    private final UserProfileRepository profiles;
    private final UserProfileReader profileCache;
    private final JobLock jobLock;
    private final AudienceLockKeys lockKeys;
    private final IdGenerator idGenerator;
    private final AuditLogWriter auditLog;
    private final ProfileChangeNotifier changes;
    private final TransactionTemplate tx;
    private final Clock clock;

    public UserSyncService(UserSyncJobRepository jobs, UserSource source, UserProfileRepository profiles,
                           UserProfileReader profileCache, JobLock jobLock, AudienceLockKeys lockKeys,
                           IdGenerator idGenerator, AuditLogWriter auditLog, ProfileChangeNotifier changes,
                           TransactionTemplate tx, Clock clock) {
        this.jobs = jobs;
        this.source = source;
        this.profiles = profiles;
        this.profileCache = profileCache;
        this.jobLock = jobLock;
        this.lockKeys = lockKeys;
        this.idGenerator = idGenerator;
        this.auditLog = auditLog;
        this.changes = changes;
        this.tx = tx;
        this.clock = clock;
    }

    public UserSyncJob start(AdminPrincipal admin) {
        UserSyncJob job = new UserSyncJob(idGenerator.nextId(), UserSyncJob.PENDING, 0, 0, null, null, null, null,
                admin.adminId(), now());
        tx.executeWithoutResult(status -> {
            if (!jobs.findUnfinished().isEmpty()) {
                throw new BizException(AudienceErrorCode.SYNC_JOB_RUNNING);
            }
            jobs.insert(job);
            auditLog.write(admin, "USER_SYNC_START", "USER_SYNC_JOB", job.id().toString(), null);
        });
        return get(job.id());
    }

    public UserSyncJob get(long jobId) {
        return jobs.findById(jobId).orElseThrow(() -> new BizException(
                com.example.marketing.common.error.CommonErrorCode.NOT_FOUND, "Sync job " + jobId + " not found"));
    }

    /**
     * Scheduler round: runs (or resumes) unfinished jobs under the {@code user-sync-job} lock.
     */
    public void runOnce() {
        jobLock.runExclusive(lockKeys.job(AudienceLockKeys.USER_SYNC_JOB), () -> {
            for (UserSyncJob job : jobs.findUnfinished()) {
                Instant now = now();
                if (jobs.claim(job.id(), now.minus(STALE_AFTER), now)) {
                    run(job);
                }
            }
        });
    }

    private void run(UserSyncJob job) {
        long cursor = job.cursorId();
        int synced = job.syncedCount();
        try {
            while (true) {
                UserSource.Page page = fetch(cursor);
                Instant now = now();
                // one transaction per page, so the read-model notice commits with the profiles (ADR-0008)
                tx.executeWithoutResult(status -> {
                    for (UserProfile user : page.users()) {
                        profiles.upsertRegistered(user, now);
                    }
                    changes.changed(page.users().stream().map(UserProfile::userId).toList());
                });
                for (UserProfile user : page.users()) {
                    profileCache.evict(user.userId());
                    cursor = Math.max(cursor, user.userId());
                }
                synced += page.users().size();
                jobs.progress(job.id(), cursor, synced, now());
                if (page.nextCursor() == null || page.users().isEmpty()) {
                    break;
                }
                cursor = page.nextCursor();
            }
            jobs.finish(job.id(), UserSyncJob.COMPLETED, null, now());
            log.info("User sync {} completed: {} users", job.id(), synced);
        } catch (RuntimeException e) {
            log.error("User sync {} failed at cursor {}", job.id(), cursor, e);
            jobs.finish(job.id(), UserSyncJob.FAILED, e.getClass().getSimpleName() + ": " + e.getMessage(), now());
        }
    }

    private UserSource.Page fetch(long cursor) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= PAGE_ATTEMPTS; attempt++) {
            try {
                return source.fetch(cursor, PAGE_SIZE);
            } catch (RuntimeException e) {
                last = e;
                log.warn("User page after {} failed (attempt {}/{})", cursor, attempt, PAGE_ATTEMPTS, e);
            }
        }
        throw last;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
