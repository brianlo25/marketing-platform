package com.example.marketing.api.audience;

import com.example.marketing.api.ServiceNames;
import com.example.marketing.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * Locks and releases audience references (docs/design/03-api.md section 2.4). Separate from
 * {@link AudienceInternalClient} because the timeouts differ (1 s / 2 s instead of 200 / 300 ms); Feign client
 * settings are keyed by {@link #CONTEXT_ID}.
 */
@FeignClient(name = ServiceNames.AUDIENCE, contextId = AudienceReferenceClient.CONTEXT_ID,
        path = "/internal/v1/audiences")
public interface AudienceReferenceClient {

    String CONTEXT_ID = "audienceReferenceClient";

    @PostMapping("/{audienceId}/references")
    ApiResponse<AudienceReferenceResponse> lock(@PathVariable("audienceId") long audienceId,
                                                @RequestBody AudienceReferenceRequest request);

    @DeleteMapping("/{audienceId}/references/{refType}/{refId}")
    ApiResponse<Void> release(@PathVariable("audienceId") long audienceId, @PathVariable("refType") String refType,
                              @PathVariable("refId") long refId);
}
