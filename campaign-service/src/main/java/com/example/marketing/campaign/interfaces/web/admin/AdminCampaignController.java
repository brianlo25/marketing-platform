package com.example.marketing.campaign.interfaces.web.admin;

import com.example.marketing.campaign.application.CampaignCommandService;
import com.example.marketing.campaign.application.CampaignQueryService;
import com.example.marketing.campaign.application.CampaignStatsService;
import com.example.marketing.campaign.application.CampaignQueryService.CampaignDetail;
import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.port.CampaignSearch;
import com.example.marketing.campaign.interfaces.dto.CampaignDtoMapper;
import com.example.marketing.campaign.interfaces.dto.CampaignRequest;
import com.example.marketing.campaign.interfaces.dto.CampaignResponse;
import com.example.marketing.campaign.interfaces.dto.CampaignStatusResponse;
import com.example.marketing.campaign.interfaces.dto.CampaignSummaryResponse;
import com.example.marketing.campaign.interfaces.dto.ReasonRequest;
import com.example.marketing.campaign.interfaces.dto.StatusLogResponse;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.common.idempotency.AdminIdempotency;
import com.example.marketing.common.idempotency.IdempotencyKeys;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin campaign API (docs/design/03-api.md section 1.1). Minimum role is OPERATOR unless stated.
 */
@Tag(name = "Admin: campaigns")
@RestController
@RequestMapping("/api/v1/admin/campaigns")
@RequireRole(Role.OPERATOR)
public class AdminCampaignController {

    private final CampaignCommandService commands;
    private final CampaignQueryService queries;
    private final CampaignDtoMapper mapper;
    private final AdminIdempotency idempotency;
    private final CampaignStatsService stats;

    public AdminCampaignController(CampaignCommandService commands, CampaignQueryService queries,
                                   CampaignDtoMapper mapper, AdminIdempotency idempotency,
                                   CampaignStatsService stats) {
        this.stats = stats;
        this.commands = commands;
        this.queries = queries;
        this.mapper = mapper;
        this.idempotency = idempotency;
    }

    @Operation(summary = "Create a draft", description = "Optional Idempotency-Key: the first response is "
            + "returned for repeated requests within 24 hours.")
    @PostMapping
    public ApiResponse<CampaignResponse> create(AdminPrincipal admin,
                                                @RequestHeader(value = IdempotencyKeys.HEADER, required = false)
                                                String idempotencyKey,
                                                @Valid @RequestBody CampaignRequest request) {
        CampaignResponse response = idempotency.execute(admin.adminId(), idempotencyKey, CampaignResponse.class,
                () -> toResponse(commands.create(admin, mapper.toDraft(request)), Map.of()));
        return ApiResponse.ok(response);
    }

    @Operation(summary = "Replace a draft", description = "Full replacement; requires the current version.")
    @PutMapping("/{id}")
    public ApiResponse<CampaignResponse> update(AdminPrincipal admin, @PathVariable long id,
                                                @Valid @RequestBody CampaignRequest request) {
        if (request.version() == null) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "version is required",
                    List.of(new FieldViolation("version", "must not be null")));
        }
        Campaign updated = commands.update(admin, id, mapper.toDraft(request), request.version());
        return ApiResponse.ok(toResponse(updated, Map.of()));
    }

    @Operation(summary = "Campaign detail with real-time remaining stock")
    @GetMapping("/{id}")
    public ApiResponse<CampaignResponse> get(@PathVariable long id) {
        CampaignDetail detail = queries.detail(id);
        return ApiResponse.ok(toResponse(detail.campaign(), detail.remainingStock()));
    }

    @Operation(summary = "List campaigns", description = "startFrom / startTo filter the start time "
            + "(ISO-8601 with offset, URL-encode '+').")
    @GetMapping
    public ApiResponse<PageResult<CampaignSummaryResponse>> list(
            @RequestParam(required = false) CampaignStatus status,
            @RequestParam(required = false) PlayType playType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            OffsetDateTime startFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            OffsetDateTime startTo,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        CampaignSearch search = new CampaignSearch(status, playType,
                startFrom == null ? null : startFrom.toInstant(), startTo == null ? null : startTo.toInstant(),
                keyword);
        return ApiResponse.ok(queries.search(search, PageQuery.of(page, size)).map(mapper::toSummary));
    }

    @Operation(summary = "Soft-delete a draft")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(AdminPrincipal admin, @PathVariable long id) {
        commands.delete(admin, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "Submit for review", description = "Runs business validation (10004 with the list of "
            + "violations) and locks the referenced audience.")
    @PostMapping("/{id}/submit")
    public ApiResponse<CampaignStatusResponse> submit(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toStatusResponse(commands.submit(admin, id)));
    }

    @Operation(summary = "Withdraw a submission (submitter only)")
    @PostMapping("/{id}/withdraw")
    public ApiResponse<CampaignStatusResponse> withdraw(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toStatusResponse(commands.withdraw(admin, id)));
    }

    @Operation(summary = "Approve (not your own campaign) and preheat")
    @RequireRole(Role.APPROVER)
    @PostMapping("/{id}/approve")
    public ApiResponse<CampaignStatusResponse> approve(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toStatusResponse(commands.approve(admin, id)));
    }

    @Operation(summary = "Reject back to draft")
    @RequireRole(Role.APPROVER)
    @PostMapping("/{id}/reject")
    public ApiResponse<CampaignStatusResponse> reject(AdminPrincipal admin, @PathVariable long id,
                                                      @Valid @RequestBody ReasonRequest request) {
        return ApiResponse.ok(mapper.toStatusResponse(commands.reject(admin, id, request.reason())));
    }

    @Operation(summary = "Take a published or running campaign offline")
    @RequireRole(Role.APPROVER)
    @PostMapping("/{id}/offline")
    public ApiResponse<CampaignStatusResponse> offline(AdminPrincipal admin, @PathVariable long id,
                                                       @Valid @RequestBody ReasonRequest request) {
        return ApiResponse.ok(mapper.toStatusResponse(commands.offline(admin, id, request.reason())));
    }

    @Operation(summary = "Campaign results (PRD CMP-310)")
    @GetMapping("/{id}/stats")
    public ApiResponse<CampaignStatsService.Stats> stats(@PathVariable long id) {
        return ApiResponse.ok(stats.stats(id));
    }

    @Operation(summary = "Re-run the preheat (PUBLISHED / RUNNING)")
    @RequireRole(Role.ADMIN)
    @PostMapping("/{id}/preheat")
    public ApiResponse<CampaignStatusResponse> preheat(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toStatusResponse(commands.preheat(admin, id)));
    }

    @Operation(summary = "Status history")
    @GetMapping("/{id}/status-logs")
    public ApiResponse<List<StatusLogResponse>> statusLogs(@PathVariable long id) {
        return ApiResponse.ok(mapper.toStatusLogResponses(queries.statusLogs(id)));
    }

    private CampaignResponse toResponse(Campaign campaign, Map<Long, Long> remainingStock) {
        return mapper.toResponse(campaign, remainingStock);
    }
}
