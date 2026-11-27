package com.example.marketing.api.audience;

import com.example.marketing.api.ServiceNames;
import com.example.marketing.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * audience-service internal API ({@code /internal/v1/**}, not routed by the gateway). Callers wrap it in an
 * infrastructure adapter with timeouts and a circuit breaker (docs/design/01-architecture.md section 5).
 */
@FeignClient(name = ServiceNames.AUDIENCE, contextId = "audienceInternalClient", path = "/internal/v1")
public interface AudienceInternalClient {

    @PostMapping("/eligibility/check")
    ApiResponse<EligibilityCheckResponse> checkEligibility(@RequestBody EligibilityCheckRequest request);
}
