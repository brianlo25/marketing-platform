package com.example.marketing.api.audience;

import com.example.marketing.api.ServiceNames;
import com.example.marketing.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * Batch audience matching for reach event tasks (docs/design/03-api.md section 2.4); short timeouts keyed by
 * {@link #CONTEXT_ID}.
 */
@FeignClient(name = ServiceNames.AUDIENCE, contextId = AudienceMatchClient.CONTEXT_ID,
        path = "/internal/v1/audiences")
public interface AudienceMatchClient {

    String CONTEXT_ID = "audienceMatchClient";

    @PostMapping("/match")
    ApiResponse<AudienceMatchResponse> match(@RequestBody AudienceMatchRequest request);
}
