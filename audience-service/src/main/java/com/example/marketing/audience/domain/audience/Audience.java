package com.example.marketing.audience.domain.audience;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.common.error.BizException;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/**
 * Audience aggregate (PRD AUD-005, AUD-006; docs/design/02-erd.md section 2.5). Rule changes never modify a
 * version: they add version N+1 and move the {@code currentVersion} pointer (PRD 6.9.4).
 */
@Getter
@Builder(toBuilder = true)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Audience {

    private final Long id;
    private final String name;
    private final String description;
    private final AudienceType type;
    private final AudienceOrigin origin;
    private final AudienceStatus status;
    /** {@code null} for imported audiences */
    private final Integer currentVersion;
    /** latest COMPLETED snapshot */
    private final Long latestSnapshotId;
    private final String createdBy;
    private final boolean deleted;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final int version;

    /**
     * A rule audience; its first rule version is v1.
     */
    public static Audience create(long id, String name, String description, AudienceType type, String createdBy,
                                  Instant now) {
        return new Audience(id, name, description, type, AudienceOrigin.RULE, AudienceStatus.ACTIVE, 1, null,
                createdBy, false, now, now, 0);
    }

    /**
     * A STATIC audience created from an uploaded id list; its only content is the import snapshot.
     */
    public static Audience imported(long id, String name, String description, String createdBy, Instant now) {
        return new Audience(id, name, description, AudienceType.STATIC, AudienceOrigin.IMPORT,
                AudienceStatus.ACTIVE, null, null, createdBy, false, now, now, 0);
    }

    public Audience rename(String newName, String newDescription, Instant now) {
        return toBuilder().name(newName).description(newDescription).updatedAt(now).build();
    }

    /**
     * Moves the current version pointer to a new version.
     *
     * @throws BizException {@code AUDIENCE_TYPE_MISMATCH} for imported audiences, which have no rules
     */
    public Audience nextVersion(Instant now) {
        requireRuleOrigin();
        return toBuilder().currentVersion(currentVersion + 1).updatedAt(now).build();
    }

    public Audience disable(Instant now) {
        return toBuilder().status(AudienceStatus.DISABLED).updatedAt(now).build();
    }

    public Audience enable(Instant now) {
        return toBuilder().status(AudienceStatus.ACTIVE).updatedAt(now).build();
    }

    public Audience markDeleted(Instant now) {
        return toBuilder().deleted(true).updatedAt(now).build();
    }

    public Audience snapshotCompleted(long snapshotId, Instant now) {
        return toBuilder().latestSnapshotId(snapshotId).updatedAt(now).build();
    }

    /**
     * New references may only select active audiences (PRD 6.9.4 rule 4).
     */
    public void requireSelectable() {
        if (status != AudienceStatus.ACTIVE) {
            throw new BizException(AudienceErrorCode.AUDIENCE_DISABLED);
        }
    }

    public void requireRuleOrigin() {
        if (origin != AudienceOrigin.RULE) {
            throw new BizException(AudienceErrorCode.AUDIENCE_TYPE_MISMATCH, "Imported audiences have no rules");
        }
    }
}
