package com.example.marketing.campaign.infrastructure.remote;

import com.example.marketing.api.audience.AudienceInternalClient;
import com.example.marketing.api.audience.EligibilityCheckRequest;
import com.example.marketing.api.audience.EligibilityCheckRequest.AudienceRef;
import com.example.marketing.api.audience.EligibilityCheckResponse;
import com.example.marketing.campaign.domain.participation.CampaignSnapshot;
import com.example.marketing.campaign.domain.port.EligibilityPort;
import com.example.marketing.common.api.ApiResponse;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.stereotype.Component;

/**
 * Eligibility through audience-service (docs/design/03-api.md section 2.4) with Feign timeouts (200 ms connect,
 * 300 ms read) and a circuit breaker; any failure surfaces as {@link EligibilityUnavailableException}, which the
 * participation flow turns into a fail-closed rejection (PRD 6.2 step 5, 7.2).
 */
@Component
public class FeignEligibilityAdapter implements EligibilityPort {

    static final String CIRCUIT_BREAKER = "audience-eligibility";

    private final AudienceInternalClient client;
    private final CircuitBreaker circuitBreaker;

    public FeignEligibilityAdapter(AudienceInternalClient client, CircuitBreakerFactory<?, ?> circuitBreakers) {
        this.client = client;
        this.circuitBreaker = circuitBreakers.create(CIRCUIT_BREAKER);
    }

    @Override
    public Verdict check(long userId, CampaignSnapshot campaign) {
        AudienceRef audience = campaign.audienceId() == null ? null
                : new AudienceRef(campaign.audienceId(), campaign.audienceVersion(), campaign.audienceSnapshotId());
        EligibilityCheckRequest request = new EligibilityCheckRequest(userId,
                campaign.minMemberLevel() == null ? null : campaign.minMemberLevel().name(),
                campaign.newCustomerOnly(), audience);
        ApiResponse<EligibilityCheckResponse> response = circuitBreaker.run(
                () -> client.checkEligibility(request),
                error -> {
                    throw new EligibilityUnavailableException("Eligibility check failed", error);
                });
        if (response == null || response.code() != 0 || response.data() == null) {
            throw new EligibilityUnavailableException("Unexpected eligibility response " + response, null);
        }
        EligibilityCheckResponse result = response.data();
        if (result.eligible()) {
            return Verdict.ELIGIBLE;
        }
        return switch (result.failedRule() == null ? "" : result.failedRule()) {
            case EligibilityCheckResponse.RULE_USER_NOT_FOUND -> Verdict.USER_NOT_FOUND;
            case EligibilityCheckResponse.RULE_MEMBER_LEVEL -> Verdict.MEMBER_LEVEL;
            case EligibilityCheckResponse.RULE_NEW_CUSTOMER -> Verdict.NEW_CUSTOMER;
            case EligibilityCheckResponse.RULE_AUDIENCE -> Verdict.AUDIENCE;
            default -> throw new EligibilityUnavailableException("Unknown failed rule " + result.failedRule(), null);
        };
    }
}
