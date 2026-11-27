package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.audience.domain.audience.Audience;
import com.example.marketing.audience.domain.audience.AudienceRepository;
import com.example.marketing.audience.domain.audience.AudienceType;
import com.example.marketing.audience.domain.snapshot.Snapshot;
import com.example.marketing.audience.domain.snapshot.SnapshotPurpose;
import com.example.marketing.audience.domain.snapshot.SnapshotRepository;
import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.security.AdminPrincipal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Snapshot requests and reads (PRD AUD-007, 6.9.5). Snapshots are computed asynchronously by
 * {@link SnapshotWorker}.
 */
@Service
public class SnapshotService {

    public static final int MAX_MEMBER_PAGE = 1000;
    public static final int DEFAULT_MEMBER_PAGE = 100;
    static final int LIST_LIMIT = 50;

    private final AudienceRepository audiences;
    private final SnapshotRepository snapshots;
    private final IdGenerator idGenerator;
    private final AuditLogWriter auditLog;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SnapshotService(AudienceRepository audiences, SnapshotRepository snapshots, IdGenerator idGenerator,
                           AuditLogWriter auditLog, TransactionTemplate tx, Clock clock) {
        this.audiences = audiences;
        this.snapshots = snapshots;
        this.idGenerator = idGenerator;
        this.auditLog = auditLog;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * Freezes the current version of a STATIC rule audience; each call creates a new snapshot id.
     */
    public Snapshot createManual(AdminPrincipal admin, long audienceId) {
        Audience audience = audience(audienceId);
        audience.requireSelectable();
        audience.requireRuleOrigin();
        if (audience.getType() != AudienceType.STATIC) {
            throw new BizException(AudienceErrorCode.AUDIENCE_TYPE_MISMATCH,
                    "Only STATIC audiences have manual snapshots; DYNAMIC ones are evaluated when used");
        }
        Snapshot snapshot = Snapshot.pending(idGenerator.nextId(), audienceId, audience.getCurrentVersion(),
                SnapshotPurpose.MANUAL, admin.adminId(), now());
        tx.executeWithoutResult(status -> {
            snapshots.insert(snapshot);
            auditLog.write(admin, "SNAPSHOT_CREATE", AudienceService.RESOURCE_TYPE, Long.toString(audienceId),
                    Map.of("snapshotId", snapshot.id().toString(), "versionNo", snapshot.versionNo()));
        });
        return get(snapshot.id());
    }

    /**
     * One-off snapshot of a DYNAMIC audience at the version a reach task locked (PRD 6.9.5 rule 2). Works for
     * disabled audiences too: existing references keep working (PRD 6.9.4 rule 4).
     */
    public Snapshot createForTask(long audienceId, Integer versionNo, String createdBy) {
        Audience audience = audience(audienceId);
        audience.requireRuleOrigin();
        if (audience.getType() != AudienceType.DYNAMIC) {
            throw new BizException(AudienceErrorCode.AUDIENCE_TYPE_MISMATCH,
                    "Task snapshots are for DYNAMIC audiences; STATIC ones use their locked snapshot");
        }
        int version = versionNo == null ? audience.getCurrentVersion() : versionNo;
        if (audiences.findVersion(audienceId, version).isEmpty()) {
            throw new BizException(AudienceErrorCode.AUDIENCE_VERSION_NOT_FOUND);
        }
        Snapshot snapshot = Snapshot.pending(idGenerator.nextId(), audienceId, version, SnapshotPurpose.TASK,
                createdBy, now());
        snapshots.insert(snapshot);
        return snapshot;
    }

    public Snapshot get(long snapshotId) {
        return snapshots.findById(snapshotId)
                .orElseThrow(() -> new BizException(AudienceErrorCode.SNAPSHOT_NOT_FOUND));
    }

    public List<Snapshot> listByAudience(long audienceId) {
        audience(audienceId);
        return snapshots.listByAudience(audienceId, LIST_LIMIT);
    }

    /**
     * Members in ascending user id order; only COMPLETED snapshots can be read.
     *
     * @param cursor last user id of the previous page, {@code null} for the first page
     */
    public CursorPage<Long> members(long snapshotId, String cursor, Integer size) {
        Snapshot snapshot = get(snapshotId);
        if (!snapshot.isCompleted()) {
            throw new BizException(AudienceErrorCode.SNAPSHOT_NOT_READY);
        }
        int limit = size == null || size < 1 ? DEFAULT_MEMBER_PAGE : Math.min(size, MAX_MEMBER_PAGE);
        long after;
        try {
            after = cursor == null || cursor.isBlank() ? 0 : Long.parseLong(cursor);
        } catch (NumberFormatException e) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "cursor is invalid");
        }
        List<Long> page = snapshots.members(snapshotId, after, limit + 1);
        boolean more = page.size() > limit;
        List<Long> items = more ? page.subList(0, limit) : page;
        return new CursorPage<>(items, more ? items.get(items.size() - 1).toString() : null);
    }

    private Audience audience(long audienceId) {
        return audiences.findById(audienceId)
                .orElseThrow(() -> new BizException(AudienceErrorCode.AUDIENCE_NOT_FOUND));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
