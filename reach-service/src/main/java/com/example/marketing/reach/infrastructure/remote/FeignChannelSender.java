package com.example.marketing.reach.infrastructure.remote;

import com.example.marketing.api.channel.ChannelSendRequest;
import com.example.marketing.api.channel.MockChannelClient;
import com.example.marketing.reach.domain.port.ChannelSender;
import com.example.marketing.reach.domain.template.Channel;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.stereotype.Component;

/**
 * Channel providers in mock-service (PRD 6.18): one circuit breaker per channel ({@code channel-APP_PUSH}, …).
 * 400 → not retryable; 429 → retryable (not a breaker failure); 5xx and timeouts → retryable and counted by the
 * breaker; an open breaker → postponed.
 */
@Component
public class FeignChannelSender implements ChannelSender {

    private static final int TOO_MANY_REQUESTS = 429;

    private final MockChannelClient client;
    private final Map<Channel, CircuitBreaker> breakers = new EnumMap<>(Channel.class);
    private final MeterRegistry meterRegistry;

    public FeignChannelSender(MockChannelClient client, CircuitBreakerFactory<?, ?> circuitBreakers,
                              MeterRegistry meterRegistry) {
        this.client = client;
        this.meterRegistry = meterRegistry;
        for (Channel channel : Channel.values()) {
            if (channel.external()) {
                breakers.put(channel, circuitBreakers.create("channel-" + channel.name()));
            }
        }
    }

    @Override
    public SendResult send(Channel channel, Outgoing message) {
        Timer.Sample sample = Timer.start(meterRegistry);
        SendResult result = breakers.get(channel).run(() -> {
            try {
                var response = client.send(channel.name(), new ChannelSendRequest(message.messageId(),
                        message.recipient(), message.title(), message.content(), message.link()));
                if (response == null || response.code() != 0 || response.data() == null) {
                    return new Retryable("unexpected provider answer");
                }
                return new Accepted(response.data().providerMsgId());
            } catch (FeignException.FeignClientException rejected) {
                if (rejected.status() == TOO_MANY_REQUESTS) {
                    return new Retryable("provider rate limit");
                }
                return new Rejected("HTTP " + rejected.status() + " " + rejected.contentUTF8());
            }
        }, error -> {
            Throwable cause = error.getCause() != null && error instanceof IllegalStateException ? error.getCause()
                    : error;
            if (error instanceof CallNotPermittedException || cause instanceof CallNotPermittedException) {
                return new CircuitOpen("circuit open for " + channel);
            }
            return new Retryable(error.getClass().getSimpleName() + ": " + error.getMessage());
        });
        sample.stop(meterRegistry.timer("mkt_channel_call_seconds", "channel", channel.name(), "outcome",
                result.getClass().getSimpleName()));
        return result;
    }
}
