package com.example.marketing.campaign.interfaces.web.internal;

import com.example.marketing.api.campaign.CampaignBrief;
import com.example.marketing.campaign.application.CampaignQueryService;
import com.example.marketing.campaign.interfaces.dto.CampaignDtoMapper;
import com.example.marketing.common.api.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service API (docs/design/03-api.md section 1.4); not routed by the gateway.
 */
@Tag(name = "Internal: campaigns")
@RestController
@RequestMapping("/internal/v1/campaigns")
public class InternalCampaignController {

    private final CampaignQueryService queries;
    private final CampaignDtoMapper mapper;

    public InternalCampaignController(CampaignQueryService queries, CampaignDtoMapper mapper) {
        this.queries = queries;
        this.mapper = mapper;
    }

    @GetMapping("/{id}/brief")
    public ApiResponse<CampaignBrief> brief(@PathVariable long id) {
        return ApiResponse.ok(mapper.toBrief(queries.get(id)));
    }
}
