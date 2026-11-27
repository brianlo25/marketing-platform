package com.example.marketing.audience.interfaces.web.admin;

import com.example.marketing.audience.application.SnapshotService;
import com.example.marketing.audience.interfaces.dto.AudienceDtoMapper;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.SnapshotResponse;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Snapshot status and members (docs/design/03-api.md section 2.2).
 */
@Tag(name = "Admin: snapshots")
@RestController
@RequestMapping("/api/v1/admin/snapshots")
@RequireRole(Role.OPERATOR)
public class AdminSnapshotController {

    private final SnapshotService snapshots;
    private final AudienceDtoMapper mapper;

    public AdminSnapshotController(SnapshotService snapshots, AudienceDtoMapper mapper) {
        this.snapshots = snapshots;
        this.mapper = mapper;
    }

    @Operation(summary = "Snapshot status and progress")
    @GetMapping("/{snapshotId}")
    public ApiResponse<SnapshotResponse> get(@PathVariable long snapshotId) {
        return ApiResponse.ok(mapper.toResponse(snapshots.get(snapshotId)));
    }

    @Operation(summary = "Members, cursor pagination", description = "size 1-1000 (default 100); 20021 until "
            + "COMPLETED.")
    @GetMapping("/{snapshotId}/members")
    public ApiResponse<CursorPage<Long>> members(@PathVariable long snapshotId,
                                                 @RequestParam(required = false) String cursor,
                                                 @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(snapshots.members(snapshotId, cursor, size));
    }
}
