package com.example.marketing.api.campaign;

import com.example.marketing.api.ServiceNames;
import com.example.marketing.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * campaign-service internal API (docs/design/03-api.md section 1.4). Settings are keyed by {@link #CONTEXT_ID}.
 */
@FeignClient(name = ServiceNames.CAMPAIGN, contextId = CampaignInternalClient.CONTEXT_ID,
        path = "/internal/v1/campaigns")
public interface CampaignInternalClient {

    String CONTEXT_ID = "campaignInternalClient";

    /**
     * 404 with {@code CAMPAIGN_NOT_FOUND} when the campaign does not exist or was deleted.
     */
    @GetMapping("/{id}/brief")
    ApiResponse<CampaignBrief> brief(@PathVariable("id") long id);
}
