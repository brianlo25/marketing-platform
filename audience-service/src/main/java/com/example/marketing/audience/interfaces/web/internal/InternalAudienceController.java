package com.example.marketing.audience.interfaces.web.internal;

import com.example.marketing.api.audience.AudienceMatchRequest;
import com.example.marketing.api.audience.AudienceMatchResponse;
import com.example.marketing.api.audience.AudienceReferenceRequest;
import com.example.marketing.api.audience.AudienceReferenceResponse;
import com.example.marketing.api.audience.SnapshotCreateRequest;
import com.example.marketing.api.audience.SnapshotStatusResponse;
import com.example.marketing.audience.application.MatchService;
import com.example.marketing.audience.application.ReferenceService;
import com.example.marketing.audience.application.SnapshotService;
import com.example.marketing.audience.domain.reference.AudienceReference;
import com.example.marketing.audience.domain.snapshot.Snapshot;
import com.example.marketing.audience.domain.snapshot.SnapshotPurpose;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service API for campaign-service and reach-service (docs/design/03-api.md section 2.4); not routed
 * by the gateway.
 */
@Tag(name = "Internal: audiences")
@RestController
@RequestMapping("/internal/v1")
public class InternalAudienceController {

    private final ReferenceService references;
    private final MatchService matches;
    private final SnapshotService snapshots;

    public InternalAudienceController(ReferenceService references, MatchService matches, SnapshotService snapshots) {
        this.references = references;
        this.matches = matches;
        this.snapshots = snapshots;
    }

    @Operation(summary = "Lock a reference", description = "DYNAMIC: current version; STATIC: latest completed "
            + "snapshot (20021 if none). Disabled audiences: 20011. Repeated calls upsert.")
    @PostMapping("/audiences/{audienceId}/references")
    public ApiResponse<AudienceReferenceResponse> lock(@PathVariable long audienceId,
                                                       @RequestBody AudienceReferenceRequest request) {
        AudienceReference locked = references.lock(audienceId, request.refType(), request.refId());
        return ApiResponse.ok(new AudienceReferenceResponse(references.typeOf(audienceId).name(),
                locked.versionNo(), locked.snapshotId()));
    }

    @Operation(summary = "Release a reference (idempotent)")
    @DeleteMapping("/audiences/{audienceId}/references/{refType}/{refId}")
    public ApiResponse<Void> release(@PathVariable long audienceId, @PathVariable String refType,
                                     @PathVariable long refId) {
        references.release(audienceId, refType, refId);
        return ApiResponse.ok();
    }

    @Operation(summary = "Batch membership (at most 100 users)")
    @PostMapping("/audiences/match")
    public ApiResponse<AudienceMatchResponse> match(@RequestBody AudienceMatchRequest request) {
        if (request.audienceId() == null) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "audienceId is required");
        }
        return ApiResponse.ok(new AudienceMatchResponse(new ArrayList<>(matches.match(request.audienceId(),
                request.versionNo(), request.snapshotId(), request.userIds()))));
    }

    @Operation(summary = "One-off snapshot of a DYNAMIC audience for a task run (asynchronous)")
    @PostMapping("/snapshots")
    public ApiResponse<SnapshotStatusResponse> createSnapshot(@RequestBody SnapshotCreateRequest request) {
        if (request.audienceId() == null) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "audienceId is required");
        }
        if (request.purpose() != null && !SnapshotPurpose.TASK.name().equals(request.purpose())) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "purpose must be TASK");
        }
        return ApiResponse.ok(status(snapshots.createForTask(request.audienceId(), request.versionNo(),
                "reach-service")));
    }

    @Operation(summary = "Snapshot status")
    @GetMapping("/snapshots/{snapshotId}")
    public ApiResponse<SnapshotStatusResponse> snapshot(@PathVariable long snapshotId) {
        return ApiResponse.ok(status(snapshots.get(snapshotId)));
    }

    @Operation(summary = "Snapshot members, cursor pagination (size at most 1,000)")
    @GetMapping("/snapshots/{snapshotId}/members")
    public ApiResponse<CursorPage<Long>> members(@PathVariable long snapshotId,
                                                 @RequestParam(required = false) String cursor,
                                                 @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(snapshots.members(snapshotId, cursor, size));
    }

    private static SnapshotStatusResponse status(Snapshot snapshot) {
        return new SnapshotStatusResponse(snapshot.id(), snapshot.status().name(), snapshot.totalCount());
    }
}
