package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.audience.Audience;
import com.example.marketing.audience.domain.audience.AudienceRepository;
import com.example.marketing.audience.domain.port.AudienceLockKeys;
import com.example.marketing.audience.domain.reference.ReferenceRepository;
import com.example.marketing.audience.domain.snapshot.Snapshot;
import com.example.marketing.audience.domain.snapshot.SnapshotRepository;
import com.example.marketing.common.lock.JobLock;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Deletes snapshots 30 days after they finished (PRD 6.9.5 rule 4, 7.6), except snapshots an active reference
 * still uses. When an audience's latest snapshot is deleted, the audience has no snapshot until a new one is
 * made.
 */
@Component
public class SnapshotCleanupJob {

    static final int BATCH = 50;
    static final int MEMBER_DELETE_BATCH = 5000;
    private static final Logger log = LoggerFactory.getLogger(SnapshotCleanupJob.class);

    private final SnapshotRepository snapshots;
    private final ReferenceRepository references;
    private final AudienceRepository audiences;
    private final JobLock jobLock;
    private final AudienceLockKeys lockKeys;
    private final Clock clock;

    public SnapshotCleanupJob(SnapshotRepository snapshots, ReferenceRepository references,
                              AudienceRepository audiences, JobLock jobLock, AudienceLockKeys lockKeys, Clock clock) {
        this.snapshots = snapshots;
        this.references = references;
        this.audiences = audiences;
        this.jobLock = jobLock;
        this.lockKeys = lockKeys;
        this.clock = clock;
    }

    /**
     * @return number of snapshots deleted
     */
    public int runOnce() {
        int[] deleted = {0};
        jobLock.runExclusive(lockKeys.job(AudienceLockKeys.SNAPSHOT_CLEANUP_JOB), () -> {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
            for (Snapshot snapshot : snapshots.findExpired(now, BATCH)) {
                if (references.isSnapshotReferenced(snapshot.id())) {
                    continue;
                }
                while (snapshots.deleteMembers(snapshot.id(), MEMBER_DELETE_BATCH) > 0) {
                    // batches keep each delete short
                }
                Optional<Audience> audience = audiences.findById(snapshot.audienceId());
                if (audience.isPresent() && snapshot.id().equals(audience.get().getLatestSnapshotId())) {
                    Audience cleared = audience.get().toBuilder().latestSnapshotId(null).updatedAt(now).build();
                    audiences.update(cleared, audience.get().getVersion());
                }
                snapshots.delete(snapshot.id());
                deleted[0]++;
            }
        });
        if (deleted[0] > 0) {
            log.info("Deleted {} expired snapshot(s)", deleted[0]);
        }
        return deleted[0];
    }
}
