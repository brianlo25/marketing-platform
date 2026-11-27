package com.example.marketing.api.channel;

import com.example.marketing.api.ServiceNames;
import com.example.marketing.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * Simulated channel providers in mock-service (PRD RCH-007, docs/design/03-api.md section 5). Answers:
 * 200 accepted; 400 not retryable (invalid recipient, content too long); 429 over the provider QPS; 5xx simulated
 * failure (retryable). Settings are keyed by {@link #CONTEXT_ID}; the read timeout is 3 s (PRD 6.18 rule 1).
 */
@FeignClient(name = ServiceNames.MOCK, contextId = MockChannelClient.CONTEXT_ID, path = "/internal/v1/channels")
public interface MockChannelClient {

    String CONTEXT_ID = "mockChannelClient";

    @PostMapping("/{channel}/send")
    ApiResponse<ChannelSendResponse> send(@PathVariable("channel") String channel,
                                          @RequestBody ChannelSendRequest request);
}
