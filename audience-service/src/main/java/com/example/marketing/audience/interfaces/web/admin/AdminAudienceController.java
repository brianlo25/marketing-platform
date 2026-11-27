package com.example.marketing.audience.interfaces.web.admin;

import com.example.marketing.audience.application.AudienceImportService;
import com.example.marketing.audience.application.AudienceService;
import com.example.marketing.audience.application.EstimateService;
import com.example.marketing.audience.application.EstimateService.Estimate;
import com.example.marketing.audience.application.MatchService;
import com.example.marketing.audience.application.SnapshotService;
import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.audience.domain.audience.AudienceStatus;
import com.example.marketing.audience.domain.audience.AudienceType;
import com.example.marketing.audience.interfaces.dto.AudienceDtoMapper;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.AudienceDetailResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.AudienceResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.CreateAudienceRequest;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.EstimateRequest;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.EstimateResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.MatchRequest;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.MatchResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.ReferenceResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.SnapshotResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.UpdateAudienceRequest;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.VersionResponse;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.idempotency.AdminIdempotency;
import com.example.marketing.common.idempotency.IdempotencyKeys;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Audiences, versions, snapshots and references (docs/design/03-api.md section 2.2). Minimum role OPERATOR.
 */
@Tag(name = "Admin: audiences")
@RestController
@RequestMapping("/api/v1/admin")
@RequireRole(Role.OPERATOR)
public class AdminAudienceController {

    /** CSV of 100,000 ids is about 2 MB. */
    static final long MAX_IMPORT_BYTES = 4L * 1024 * 1024;

    private final AudienceService audiences;
    private final AudienceImportService imports;
    private final EstimateService estimates;
    private final SnapshotService snapshots;
    private final MatchService matches;
    private final AudienceDtoMapper mapper;
    private final AdminIdempotency idempotency;

    public AdminAudienceController(AudienceService audiences, AudienceImportService imports,
                                   EstimateService estimates, SnapshotService snapshots, MatchService matches,
                                   AudienceDtoMapper mapper, AdminIdempotency idempotency) {
        this.audiences = audiences;
        this.imports = imports;
        this.estimates = estimates;
        this.snapshots = snapshots;
        this.matches = matches;
        this.mapper = mapper;
        this.idempotency = idempotency;
    }

    @Operation(summary = "Create an audience (v1)", description = "Rule tree errors: 20003 with "
            + "[{path, message}]. Optional Idempotency-Key.")
    @PostMapping("/audiences")
    public ApiResponse<AudienceDetailResponse> create(AdminPrincipal admin,
                                                      @RequestHeader(value = IdempotencyKeys.HEADER, required = false)
                                                      String idempotencyKey,
                                                      @Valid @RequestBody CreateAudienceRequest request) {
        return ApiResponse.ok(idempotency.execute(admin.adminId(), idempotencyKey, AudienceDetailResponse.class,
                () -> mapper.toResponse(audiences.detail(audiences.create(admin, request.name(),
                        request.description(), request.type(), request.ruleTree()).getId()))));
    }

    @Operation(summary = "Rename; with ruleTree create version N+1")
    @PutMapping("/audiences/{id}")
    public ApiResponse<AudienceDetailResponse> update(AdminPrincipal admin, @PathVariable long id,
                                                      @Valid @RequestBody UpdateAudienceRequest request) {
        audiences.update(admin, id, request.name(), request.description(), request.ruleTree());
        return ApiResponse.ok(mapper.toResponse(audiences.detail(id)));
    }

    @Operation(summary = "Audience detail: current rule, latest snapshot, active references")
    @GetMapping("/audiences/{id}")
    public ApiResponse<AudienceDetailResponse> get(@PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(audiences.detail(id)));
    }

    @Operation(summary = "List audiences")
    @GetMapping("/audiences")
    public ApiResponse<PageResult<AudienceResponse>> list(@RequestParam(required = false) AudienceType type,
                                                          @RequestParam(required = false) AudienceStatus status,
                                                          @RequestParam(required = false) String keyword,
                                                          @RequestParam(required = false) Integer page,
                                                          @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(audiences.list(type, status, keyword, PageQuery.of(page, size)).map(mapper::toResponse));
    }

    @Operation(summary = "Disable: existing references keep working, new ones cannot select it")
    @PostMapping("/audiences/{id}/disable")
    public ApiResponse<AudienceResponse> disable(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(audiences.disable(admin, id)));
    }

    @Operation(summary = "Enable")
    @PostMapping("/audiences/{id}/enable")
    public ApiResponse<AudienceResponse> enable(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(audiences.enable(admin, id)));
    }

    @Operation(summary = "Delete", description = "20012 while referenced.")
    @DeleteMapping("/audiences/{id}")
    public ApiResponse<Void> delete(AdminPrincipal admin, @PathVariable long id) {
        audiences.delete(admin, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "Version history, newest first")
    @GetMapping("/audiences/{id}/versions")
    public ApiResponse<List<VersionResponse>> versions(@PathVariable long id) {
        return ApiResponse.ok(audiences.versions(id).stream().map(mapper::toResponse).toList());
    }

    @Operation(summary = "Rule tree of one version")
    @GetMapping("/audiences/{id}/versions/{versionNo}")
    public ApiResponse<VersionResponse> version(@PathVariable long id, @PathVariable int versionNo) {
        return ApiResponse.ok(mapper.toResponse(audiences.version(id, versionNo)));
    }

    @Operation(summary = "Campaigns and tasks bound to the audience")
    @GetMapping("/audiences/{id}/references")
    public ApiResponse<List<ReferenceResponse>> references(@PathVariable long id) {
        return ApiResponse.ok(audiences.references(id).stream().map(mapper::toResponse).toList());
    }

    @Operation(summary = "Estimate the size of an unsaved rule tree", description = "Elasticsearch count when the "
            + "rule translates exactly, otherwise candidates evaluated on MySQL data (all up to 10,000, else a "
            + "2,000 sample). Without Elasticsearch: MySQL, exact up to 200,000 users.")
    @PostMapping("/audiences/estimate")
    public ApiResponse<EstimateResponse> estimate(@Valid @RequestBody EstimateRequest request) {
        Estimate estimate = estimates.estimate(request.ruleTree());
        return ApiResponse.ok(new EstimateResponse(estimate.estimatedCount(), estimate.exact(),
                estimate.source().name(), estimate.candidateCount(), estimate.sampleSize(), estimate.elapsedMs()));
    }

    @Operation(summary = "Create a STATIC audience from a CSV of user ids", description = "One id per line, at "
            + "most 100,000; the import snapshot is completed in the same call. Optional Idempotency-Key.")
    @PostMapping(value = "/audiences/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<AudienceDetailResponse> importIds(AdminPrincipal admin,
                                                         @RequestHeader(value = IdempotencyKeys.HEADER,
                                                                 required = false) String idempotencyKey,
                                                         @RequestParam("name") String name,
                                                         @RequestParam(value = "description", required = false)
                                                         String description,
                                                         @RequestPart("file") MultipartFile file) {
        if (file.isEmpty() || file.getSize() > MAX_IMPORT_BYTES) {
            throw new BizException(AudienceErrorCode.IMPORT_FILE_INVALID, "File must be 1 byte to 4 MB");
        }
        String content;
        try {
            content = new String(file.getBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new BizException(AudienceErrorCode.IMPORT_FILE_INVALID, "File cannot be read");
        }
        return ApiResponse.ok(idempotency.execute(admin.adminId(), idempotencyKey, AudienceDetailResponse.class,
                () -> mapper.toResponse(audiences.detail(imports.importIds(admin, name, description, content)
                        .getId()))));
    }

    @Operation(summary = "Create a snapshot of a STATIC audience (asynchronous)", description = "Each call "
            + "creates a new snapshot id; poll GET /snapshots/{id}. Optional Idempotency-Key.")
    @PostMapping("/audiences/{id}/snapshots")
    public ApiResponse<SnapshotResponse> createSnapshot(AdminPrincipal admin, @PathVariable long id,
                                                        @RequestHeader(value = IdempotencyKeys.HEADER,
                                                                required = false) String idempotencyKey) {
        return ApiResponse.ok(idempotency.execute(admin.adminId(), idempotencyKey, SnapshotResponse.class,
                () -> mapper.toResponse(snapshots.createManual(admin, id))));
    }

    @Operation(summary = "Snapshots of an audience, newest first (at most 50)")
    @GetMapping("/audiences/{id}/snapshots")
    public ApiResponse<List<SnapshotResponse>> snapshots(@PathVariable long id) {
        return ApiResponse.ok(snapshots.listByAudience(id).stream().map(mapper::toResponse).toList());
    }

    @Operation(summary = "Debug: which users match", description = "versionNo or snapshotId; neither = current "
            + "version (DYNAMIC) or latest snapshot (STATIC).")
    @PostMapping("/audiences/{id}/match")
    public ApiResponse<MatchResponse> match(@PathVariable long id, @Valid @RequestBody MatchRequest request) {
        return ApiResponse.ok(new MatchResponse(new ArrayList<>(
                matches.match(id, request.versionNo(), request.snapshotId(), request.userIds()))));
    }
}
