package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.audience.domain.audience.Audience;
import com.example.marketing.audience.domain.audience.AudienceRepository;
import com.example.marketing.audience.domain.audience.AudienceType;
import com.example.marketing.audience.domain.reference.AudienceReference;
import com.example.marketing.audience.domain.reference.ReferenceRepository;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.id.IdGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;

/**
 * Binds campaigns and reach tasks to an audience (PRD 6.9.4 rule 3): DYNAMIC audiences lock the current version,
 * STATIC ones the latest COMPLETED snapshot. Locking again upserts; releasing is idempotent.
 */
@Service
public class ReferenceService {

    private final AudienceRepository audiences;
    private final ReferenceRepository references;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public ReferenceService(AudienceRepository audiences, ReferenceRepository references, IdGenerator idGenerator,
                            Clock clock) {
        this.audiences = audiences;
        this.references = references;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    public AudienceReference lock(long audienceId, String refType, Long refId) {
        if (!AudienceReference.isValidRefType(refType) || refId == null || refId <= 0) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "refType must be CAMPAIGN or REACH_TASK with a refId");
        }
        Audience audience = audiences.findById(audienceId)
                .orElseThrow(() -> new BizException(AudienceErrorCode.AUDIENCE_NOT_FOUND));
        audience.requireSelectable();
        Integer versionNo = null;
        Long snapshotId = null;
        if (audience.getType() == AudienceType.STATIC) {
            if (audience.getLatestSnapshotId() == null) {
                throw new BizException(AudienceErrorCode.SNAPSHOT_NOT_READY,
                        "STATIC audience has no completed snapshot yet");
            }
            snapshotId = audience.getLatestSnapshotId();
        } else {
            versionNo = audience.getCurrentVersion();
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        AudienceReference reference = new AudienceReference(idGenerator.nextId(), audienceId, refType, refId,
                versionNo, snapshotId, true, now, now);
        references.upsert(reference);
        return reference;
    }

    public void release(long audienceId, String refType, long refId) {
        references.release(audienceId, refType, refId, clock.instant().truncatedTo(ChronoUnit.MILLIS));
    }

    public AudienceType typeOf(long audienceId) {
        return audiences.findById(audienceId).map(Audience::getType)
                .orElseThrow(() -> new BizException(AudienceErrorCode.AUDIENCE_NOT_FOUND));
    }
}
