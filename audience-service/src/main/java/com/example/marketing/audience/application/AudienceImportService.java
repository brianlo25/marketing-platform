package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.audience.Audience;
import com.example.marketing.audience.domain.audience.AudienceRepository;
import com.example.marketing.audience.domain.audience.UserIdList;
import com.example.marketing.audience.domain.snapshot.Snapshot;
import com.example.marketing.audience.domain.snapshot.SnapshotPurpose;
import com.example.marketing.audience.domain.snapshot.SnapshotRepository;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.security.AdminPrincipal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates a STATIC audience from an uploaded id list (PRD AUD-010). The audience and a RUNNING import snapshot
 * are created first; members are written in batches, then the snapshot is completed and becomes the audience's
 * latest snapshot. If writing fails, the snapshot is marked FAILED and the audience has no usable snapshot.
 */
@Service
public class AudienceImportService {

    private static final Logger log = LoggerFactory.getLogger(AudienceImportService.class);

    private final AudienceRepository audiences;
    static final int IMPORT_CHUNK = 5_000;

    private final SnapshotRepository snapshots;
    private final IdGenerator idGenerator;
    private final AuditLogWriter auditLog;
    private final TransactionTemplate tx;
    private final Clock clock;

    public AudienceImportService(AudienceRepository audiences, SnapshotRepository snapshots, IdGenerator idGenerator,
                                 AuditLogWriter auditLog, TransactionTemplate tx, Clock clock) {
        this.audiences = audiences;
        this.snapshots = snapshots;
        this.idGenerator = idGenerator;
        this.auditLog = auditLog;
        this.tx = tx;
        this.clock = clock;
    }

    public Audience importIds(AdminPrincipal admin, String name, String description, String content) {
        AudienceService.requireName(name);
        Set<Long> userIds = UserIdList.parse(content);
        Instant now = now();
        Audience audience = Audience.imported(idGenerator.nextId(), name.trim(), description, admin.adminId(), now);
        Snapshot pending = Snapshot.pending(idGenerator.nextId(), audience.getId(), null, SnapshotPurpose.IMPORT,
                admin.adminId(), now);
        tx.executeWithoutResult(status -> {
            audiences.insert(audience);
            snapshots.insert(pending);
            auditLog.write(admin, "AUDIENCE_IMPORT", AudienceService.RESOURCE_TYPE, audience.getId().toString(),
                    Map.of("snapshotId", pending.id().toString(), "count", userIds.size()));
        });
        snapshots.claim(pending.id(), now);
        try {
            // in chunks with a heartbeat, so that a long import is not taken for an interrupted one
            List<Long> ids = List.copyOf(userIds);
            for (int from = 0; from < ids.size(); from += IMPORT_CHUNK) {
                List<Long> chunk = ids.subList(from, Math.min(from + IMPORT_CHUNK, ids.size()));
                snapshots.insertMembers(pending.id(), chunk);
                snapshots.progress(pending.id(), from + chunk.size(), from + chunk.size(), now());
            }
        } catch (RuntimeException e) {
            log.error("Import snapshot {} failed", pending.id(), e);
            Instant failedAt = now();
            snapshots.fail(pending.id(), e.getClass().getSimpleName() + ": " + e.getMessage(), failedAt,
                    Snapshot.expireAt(failedAt));
            throw e;
        }
        Instant finished = now();
        snapshots.complete(pending.id(), userIds.size(), userIds.size(), finished, Snapshot.expireAt(finished));
        Audience stored = audiences.findById(audience.getId()).orElseThrow();
        audiences.update(stored.snapshotCompleted(pending.id(), finished), stored.getVersion());
        return audiences.findById(audience.getId()).orElseThrow();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
