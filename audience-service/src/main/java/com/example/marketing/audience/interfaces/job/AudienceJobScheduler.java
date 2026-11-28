package com.example.marketing.audience.interfaces.job;

import com.example.marketing.audience.application.SnapshotCleanupJob;
import com.example.marketing.audience.application.SnapshotWorker;
import com.example.marketing.audience.application.UserSyncService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Triggers the scheduled jobs; each job takes its own distributed lock. Disabled with
 * {@code mkt.audience.jobs.enabled=false} (tests call the jobs directly).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "mkt.audience.jobs", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AudienceJobScheduler {

    private final SnapshotWorker snapshotWorker;
    private final UserSyncService userSync;
    private final SnapshotCleanupJob cleanup;

    public AudienceJobScheduler(SnapshotWorker snapshotWorker, UserSyncService userSync, SnapshotCleanupJob cleanup) {
        this.snapshotWorker = snapshotWorker;
        this.userSync = userSync;
        this.cleanup = cleanup;
    }

    @Scheduled(fixedDelayString = "${mkt.audience.jobs.snapshot-interval:PT5S}",
            initialDelayString = "${mkt.audience.jobs.initial-delay:PT10S}")
    public void snapshots() {
        snapshotWorker.runOnce();
    }

    @Scheduled(fixedDelayString = "${mkt.audience.jobs.user-sync-interval:PT5S}",
            initialDelayString = "${mkt.audience.jobs.initial-delay:PT10S}")
    public void userSync() {
        userSync.runOnce();
    }

    @Scheduled(fixedDelayString = "${mkt.audience.jobs.snapshot-cleanup-interval:PT1H}",
            initialDelayString = "${mkt.audience.jobs.initial-delay:PT10S}")
    public void snapshotCleanup() {
        cleanup.runOnce();
    }
}
