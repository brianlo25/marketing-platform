package com.example.marketing.audience.interfaces.dto;

import com.example.marketing.audience.domain.audience.AudienceOrigin;
import com.example.marketing.audience.domain.audience.AudienceStatus;
import com.example.marketing.audience.domain.audience.AudienceType;
import com.example.marketing.audience.domain.rule.RawRuleNode;
import com.example.marketing.audience.domain.snapshot.SnapshotPurpose;
import com.example.marketing.audience.domain.snapshot.SnapshotStatus;
import com.example.marketing.audience.domain.tag.TagCategory;
import com.example.marketing.audience.domain.tag.TagDataType;
import com.example.marketing.audience.domain.tag.TagSource;
import com.example.marketing.audience.domain.tag.TagStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/**
 * Request and response bodies of the audience admin API (docs/design/03-api.md sections 2.1–2.3).
 */
public final class AudienceDtos {

    private AudienceDtos() {
    }

    public record CreateTagRequest(@NotBlank String code, @NotBlank @Size(max = 100) String name,
                                   @Size(max = 500) String description, @NotNull TagDataType dataType,
                                   List<String> enumValues, boolean ordered) {
    }

    /**
     * Full replacement of the editable fields; {@code enumValues} may only append options.
     */
    public record UpdateTagRequest(@NotBlank @Size(max = 100) String name, @Size(max = 500) String description,
                                   List<String> enumValues, TagStatus status) {
    }

    /**
     * One custom value; {@code value = null} removes the user's value.
     */
    public record TagValueItem(Long userId, Object value) {
    }

    public record TagValuesResponse(int written) {
    }

    /**
     * @param operators operators the tag supports (PRD 6.9.2)
     */
    public record TagResponse(String code, String name, String description, TagCategory category,
                              TagDataType dataType, List<String> enumValues, boolean ordered, TagSource source,
                              boolean builtin, TagStatus status, List<String> operators) {
    }

    public record CreateAudienceRequest(@NotBlank @Size(max = 100) String name, @Size(max = 500) String description,
                                        @NotNull AudienceType type, @NotNull RawRuleNode ruleTree) {
    }

    /**
     * Rename; with {@code ruleTree} a new version is created.
     */
    public record UpdateAudienceRequest(@NotBlank @Size(max = 100) String name, @Size(max = 500) String description,
                                        RawRuleNode ruleTree) {
    }

    public record EstimateRequest(@NotNull RawRuleNode ruleTree) {
    }

    /**
     * @param source         {@code ES} or {@code MYSQL} (Elasticsearch unavailable)
     * @param candidateCount Elasticsearch candidates, or the number of users when the source is MySQL
     */
    public record EstimateResponse(long estimatedCount, boolean exact, String source, long candidateCount,
                                   int sampleSize, long elapsedMs) {
    }

    public record MatchRequest(@NotNull @Size(min = 1, max = 100) List<Long> userIds, Integer versionNo,
                               Long snapshotId) {
    }

    public record MatchResponse(List<Long> matchedUserIds) {
    }

    public record AudienceResponse(Long id, String name, String description, AudienceType type,
                                   AudienceOrigin origin, AudienceStatus status, Integer currentVersion,
                                   Long latestSnapshotId, String createdBy, Instant createdAt, Instant updatedAt) {
    }

    /**
     * @param ruleTree         rule of the current version ({@code null} for imported audiences)
     * @param activeReferences campaigns and tasks currently bound to the audience
     */
    public record AudienceDetailResponse(AudienceResponse audience, RawRuleNode ruleTree,
                                         SnapshotResponse latestSnapshot, int activeReferences) {
    }

    public record VersionResponse(int versionNo, RawRuleNode ruleTree, int leafCount, int depth, String createdBy,
                                  Instant createdAt) {
    }

    public record SnapshotResponse(Long id, Long audienceId, Integer versionNo, SnapshotPurpose purpose,
                                   SnapshotStatus status, int totalCount, int scannedUsers, String errorMessage,
                                   Instant startedAt, Instant finishedAt, Instant expireAt, String createdBy,
                                   Instant createdAt) {
    }

    public record ReferenceResponse(String refType, Long refId, Integer versionNo, Long snapshotId, boolean active,
                                    Instant updatedAt) {
    }

    public record SyncJobResponse(Long id, String status, Long cursor, int syncedCount, String errorMessage,
                                  Instant startedAt, Instant finishedAt, String createdBy, Instant createdAt) {
    }
}
