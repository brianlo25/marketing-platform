package com.example.marketing.campaign.infrastructure.remote;

import com.example.marketing.api.audience.AudienceReferenceClient;
import com.example.marketing.api.audience.AudienceReferenceRequest;
import com.example.marketing.api.audience.AudienceReferenceResponse;
import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.model.AudienceLock;
import com.example.marketing.campaign.domain.model.AudienceType;
import com.example.marketing.campaign.domain.port.AudienceReferencePort;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.FieldViolation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.stereotype.Component;

/**
 * Audience references through audience-service (docs/design/03-api.md section 2.4), with Feign timeouts
 * (1 s / 2 s) and a circuit breaker. Called outside DB transactions on submit and when a campaign finishes.
 *
 * <ul>
 *   <li>audience-service rejected the lock (4xx: audience missing or disabled, STATIC audience without a
 *       completed snapshot) → {@code CAMPAIGN_VALIDATION_FAILED} with the reason on
 *       {@code eligibility.audienceId}; these answers do not count as circuit-breaker failures.</li>
 *   <li>audience-service unavailable (timeout, 5xx, open circuit) → {@code AUDIENCE_REFERENCE_FAILED} (503),
 *       the operator can retry.</li>
 * </ul>
 */
@Component
public class FeignAudienceReferenceAdapter implements AudienceReferencePort {

    static final String CIRCUIT_BREAKER = "audience-reference";
    static final String FIELD = "eligibility.audienceId";
    private static final Logger log = LoggerFactory.getLogger(FeignAudienceReferenceAdapter.class);

    private final AudienceReferenceClient client;
    private final CircuitBreaker circuitBreaker;
    private final ObjectMapper objectMapper;

    public FeignAudienceReferenceAdapter(AudienceReferenceClient client, CircuitBreakerFactory<?, ?> circuitBreakers,
                                         ObjectMapper objectMapper) {
        this.client = client;
        this.circuitBreaker = circuitBreakers.create(CIRCUIT_BREAKER);
        this.objectMapper = objectMapper;
    }

    @Override
    public AudienceLock lock(long audienceId, long campaignId) {
        AudienceReferenceRequest request = new AudienceReferenceRequest(AudienceReferenceRequest.REF_TYPE_CAMPAIGN,
                campaignId);
        Answer answer = circuitBreaker.run(() -> {
            try {
                return new Answer(client.lock(audienceId, request), null);
            } catch (FeignException.FeignClientException rejected) {
                return new Answer(null, rejected);
            }
        }, error -> {
            throw new BizException(CampaignErrorCode.AUDIENCE_REFERENCE_FAILED,
                    "Audience service is unavailable; retry later", null, error);
        });
        if (answer.rejected() != null) {
            throw new BizException(CampaignErrorCode.CAMPAIGN_VALIDATION_FAILED, "Audience cannot be used",
                    List.of(new FieldViolation(FIELD, reason(answer.rejected()))));
        }
        ApiResponse<AudienceReferenceResponse> response = answer.response();
        if (response == null || response.code() != 0 || response.data() == null
                || response.data().audienceType() == null) {
            throw new BizException(CampaignErrorCode.AUDIENCE_REFERENCE_FAILED,
                    "Unexpected audience reference response");
        }
        AudienceReferenceResponse data = response.data();
        return new AudienceLock(AudienceType.valueOf(data.audienceType()), data.versionNo(), data.snapshotId());
    }

    @Override
    public void release(long audienceId, long campaignId) {
        try {
            circuitBreaker.run(() -> client.release(audienceId, AudienceReferenceRequest.REF_TYPE_CAMPAIGN,
                    campaignId), error -> {
                        throw new IllegalStateException("Audience reference release failed", error);
                    });
        } catch (RuntimeException e) {
            // best effort (PRD 6.9.4): a leftover reference only blocks deleting the audience
            log.warn("Cannot release audience {} of campaign {}", audienceId, campaignId, e);
        }
    }

    private String reason(FeignException rejected) {
        try {
            JsonNode body = objectMapper.readTree(rejected.contentUTF8());
            return body.path("code").asText() + " " + body.path("message").asText();
        } catch (Exception e) {
            return "HTTP " + rejected.status();
        }
    }

    private record Answer(ApiResponse<AudienceReferenceResponse> response, FeignException rejected) {
    }
}
