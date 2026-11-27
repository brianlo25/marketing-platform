package com.example.marketing.audience.interfaces.web.internal;

import com.example.marketing.api.audience.EligibilityCheckRequest;
import com.example.marketing.api.audience.EligibilityCheckResponse;
import com.example.marketing.audience.application.EligibilityService;
import com.example.marketing.common.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service API (not routed by the gateway); called by campaign-service on every participation with
 * thresholds.
 */
@Tag(name = "Internal: eligibility")
@RestController
@RequestMapping("/internal/v1/eligibility")
public class InternalEligibilityController {

    private final EligibilityService eligibility;

    public InternalEligibilityController(EligibilityService eligibility) {
        this.eligibility = eligibility;
    }

    @Operation(summary = "Check participation thresholds", description = "Order: user exists → member level → "
            + "new customer → audience. failedRule: USER_NOT_FOUND, MEMBER_LEVEL, NEW_CUSTOMER, AUDIENCE.")
    @PostMapping("/check")
    public ApiResponse<EligibilityCheckResponse> check(@RequestBody EligibilityCheckRequest request) {
        return ApiResponse.ok(eligibility.check(request));
    }
}
