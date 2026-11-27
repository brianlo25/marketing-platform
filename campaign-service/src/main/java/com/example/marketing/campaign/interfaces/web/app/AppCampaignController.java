package com.example.marketing.campaign.interfaces.web.app;

import com.example.marketing.campaign.application.participation.ParticipationQueryService;
import com.example.marketing.campaign.application.participation.ParticipationService;
import com.example.marketing.campaign.domain.participation.ParticipationOutcome;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtoMapper;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.AppCampaignResponse;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.CouponResponse;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.ParticipationRecord;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.idempotency.IdempotencyKeys;
import com.example.marketing.common.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * App API (docs/design/03-api.md section 1.3). The user comes from the gateway's {@code X-User-Id}.
 */
@Tag(name = "App: campaigns")
@RestController
@RequestMapping("/api/v1/app")
public class AppCampaignController {

    private final ParticipationService participation;
    private final ParticipationQueryService queries;
    private final ParticipationDtoMapper mapper;

    public AppCampaignController(ParticipationService participation, ParticipationQueryService queries,
                                 ParticipationDtoMapper mapper) {
        this.participation = participation;
        this.queries = queries;
        this.mapper = mapper;
    }

    @Operation(summary = "Campaign info with prize availability and my remaining participations")
    @GetMapping("/campaigns/{id}")
    public ApiResponse<AppCampaignResponse> campaign(UserPrincipal user, @PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(queries.appCampaign(id, user.userId())));
    }

    @Operation(summary = "Participate (claim a coupon or draw)", description = "Idempotency-Key is required; "
            + "the same key returns the first final result for 24 hours.")
    @PostMapping("/campaigns/{id}/participations")
    public ApiResponse<ParticipationOutcome> participate(UserPrincipal user, @PathVariable long id,
                                                         @RequestHeader(value = IdempotencyKeys.HEADER,
                                                                 required = false) String idempotencyKey) {
        return ApiResponse.ok(participation.participate(user, id, idempotencyKey));
    }

    @Operation(summary = "My participations, newest first (cursor pagination)")
    @GetMapping("/participations")
    public ApiResponse<CursorPage<ParticipationRecord>> participations(
            UserPrincipal user, @RequestParam(required = false) Long campaignId,
            @RequestParam(required = false) Long cursor, @RequestParam(required = false) Integer size) {
        CursorPage<com.example.marketing.campaign.domain.participation.Participation> page =
                queries.myParticipations(user.userId(), campaignId, cursor, size);
        return ApiResponse.ok(new CursorPage<>(page.items().stream().map(mapper::toRecord).toList(),
                page.nextCursor()));
    }

    @Operation(summary = "My coupon wallet", description = "status: AVAILABLE (default), USED, EXPIRED")
    @GetMapping("/coupons")
    public ApiResponse<CursorPage<CouponResponse>> coupons(UserPrincipal user,
                                                           @RequestParam(required = false) String status,
                                                           @RequestParam(required = false) Long cursor,
                                                           @RequestParam(required = false) Integer size) {
        Instant now = queries.now();
        CursorPage<com.example.marketing.campaign.domain.participation.UserCoupon> page =
                queries.myCoupons(user.userId(), status, cursor, size);
        return ApiResponse.ok(new CursorPage<>(page.items().stream().map(c -> mapper.toResponse(c, now)).toList(),
                page.nextCursor()));
    }
}
