package com.example.marketing.campaign.interfaces.web.admin;

import com.example.marketing.campaign.application.participation.CampaignRuntimeService;
import com.example.marketing.campaign.application.participation.ParticipationQueryService;
import com.example.marketing.campaign.application.participation.ReconcileService;
import com.example.marketing.campaign.domain.participation.ReconcileReport;
import com.example.marketing.campaign.domain.port.ParticipationRepository.ParticipationSearch;
import com.example.marketing.campaign.interfaces.dto.CampaignDtoMapper;
import com.example.marketing.campaign.interfaces.dto.CampaignStatusResponse;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtoMapper;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.CouponResponse;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.ExtendRequest;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.ParticipationRecord;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.StockIncreaseRequest;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin participation, running-campaign adjustments, reconciliation and coupon queries
 * (docs/design/03-api.md section 1.1).
 */
@Tag(name = "Admin: participation")
@RestController
@RequestMapping("/api/v1/admin")
@RequireRole(Role.OPERATOR)
public class AdminParticipationController {

    private final ParticipationQueryService queries;
    private final CampaignRuntimeService runtime;
    private final ReconcileService reconcile;
    private final ParticipationDtoMapper mapper;
    private final CampaignDtoMapper campaignMapper;

    public AdminParticipationController(ParticipationQueryService queries, CampaignRuntimeService runtime,
                                        ReconcileService reconcile, ParticipationDtoMapper mapper,
                                        CampaignDtoMapper campaignMapper) {
        this.queries = queries;
        this.runtime = runtime;
        this.reconcile = reconcile;
        this.mapper = mapper;
        this.campaignMapper = campaignMapper;
    }

    @Operation(summary = "Participation records of a campaign")
    @GetMapping("/campaigns/{id}/participations")
    public ApiResponse<PageResult<ParticipationRecord>> participations(
            @PathVariable long id, @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String result,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        ParticipationSearch search = new ParticipationSearch(id, userId, blankToNull(result),
                from == null ? null : from.toInstant(), to == null ? null : to.toInstant());
        return ApiResponse.ok(queries.campaignParticipations(search, PageQuery.of(page, size)).map(mapper::toRecord));
    }

    @Operation(summary = "Increase prize stock of a running campaign (only increases)")
    @RequireRole(Role.APPROVER)
    @PostMapping("/campaigns/{id}/prizes/{prizeId}/stock-increase")
    public ApiResponse<CampaignStatusResponse> increaseStock(AdminPrincipal admin, @PathVariable long id,
                                                             @PathVariable long prizeId,
                                                             @Valid @RequestBody StockIncreaseRequest request) {
        return ApiResponse.ok(campaignMapper.toStatusResponse(
                runtime.increaseStock(admin, id, prizeId, request.delta(), request.version())));
    }

    @Operation(summary = "Extend the end time of a running campaign (only later)")
    @RequireRole(Role.APPROVER)
    @PostMapping("/campaigns/{id}/extend")
    public ApiResponse<CampaignStatusResponse> extend(AdminPrincipal admin, @PathVariable long id,
                                                      @Valid @RequestBody ExtendRequest request) {
        return ApiResponse.ok(campaignMapper.toStatusResponse(
                runtime.extend(admin, id, request.endAt(), request.version())));
    }

    @Operation(summary = "Reconcile Redis and DB now", description = "Returns null data when the campaign is not "
            + "preheated.")
    @RequireRole(Role.ADMIN)
    @PostMapping("/campaigns/{id}/reconcile")
    public ApiResponse<ReconcileReport> reconcile(@PathVariable long id) {
        return ApiResponse.ok(reconcile.reconcile(id, ReconcileService.TRIGGER_MANUAL).orElse(null));
    }

    @Operation(summary = "Reconciliation reports")
    @RequireRole(Role.ADMIN)
    @GetMapping("/reconcile-reports")
    public ApiResponse<PageResult<ReconcileReport>> reports(@RequestParam(required = false) Long campaignId,
                                                            @RequestParam(required = false) String status,
                                                            @RequestParam(required = false) Integer page,
                                                            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(queries.reports(campaignId, blankToNull(status), PageQuery.of(page, size)));
    }

    @Operation(summary = "User coupons")
    @GetMapping("/coupons")
    public ApiResponse<PageResult<CouponResponse>> coupons(@RequestParam(required = false) Long userId,
                                                           @RequestParam(required = false) Long campaignId,
                                                           @RequestParam(required = false) String status,
                                                           @RequestParam(required = false) Integer page,
                                                           @RequestParam(required = false) Integer size) {
        Instant now = queries.now();
        return ApiResponse.ok(queries.coupons(userId, campaignId, blankToNull(status), PageQuery.of(page, size))
                .map(c -> mapper.toResponse(c, now)));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
