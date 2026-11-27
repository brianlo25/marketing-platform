package com.example.marketing.reach.infrastructure.remote;

import com.example.marketing.api.campaign.CampaignInternalClient;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.port.CampaignGateway;
import feign.FeignException;
import java.util.List;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.stereotype.Component;

/**
 * campaign-service brief lookup for conversion goals (docs/design/03-api.md section 1.4).
 */
@Component
public class FeignCampaignGateway implements CampaignGateway {

    static final String CIRCUIT_BREAKER = "campaign";

    private final CampaignInternalClient client;
    private final CircuitBreaker circuitBreaker;

    public FeignCampaignGateway(CampaignInternalClient client, CircuitBreakerFactory<?, ?> circuitBreakers) {
        this.client = client;
        this.circuitBreaker = circuitBreakers.create(CIRCUIT_BREAKER);
    }

    @Override
    public void requireExists(long campaignId) {
        Boolean found = circuitBreaker.run(() -> {
            try {
                var response = client.brief(campaignId);
                return response != null && response.code() == 0 && response.data() != null;
            } catch (FeignException.FeignClientException rejected) {
                return false;
            }
        }, error -> {
            throw new BizException(ReachErrorCode.DEPENDENCY_UNAVAILABLE, "campaign-service is unavailable", null,
                    error);
        });
        if (!Boolean.TRUE.equals(found)) {
            throw new BizException(ReachErrorCode.GOAL_CAMPAIGN_INVALID, null,
                    List.of(new FieldViolation("conversionGoal.campaignId", "campaign does not exist")));
        }
    }
}
