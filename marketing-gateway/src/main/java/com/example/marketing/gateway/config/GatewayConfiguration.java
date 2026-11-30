package com.example.marketing.gateway.config;

import com.example.marketing.gateway.auth.IdentityFilter;
import com.example.marketing.gateway.auth.TokenVerifier;
import com.example.marketing.gateway.ratelimit.RateLimitFilter;
import com.example.marketing.gateway.ratelimit.RedisRateLimiter;
import com.example.marketing.gateway.web.ClientIps;
import com.example.marketing.gateway.web.ConsoleFilter;
import com.example.marketing.gateway.web.GatewayExceptionHandler;
import com.example.marketing.gateway.web.GatewayErrors;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

/**
 * Gateway components: token verification, identity headers, rate limits and error responses.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GatewayProperties.class)
public class GatewayConfiguration {

    @Bean
    public GatewayErrors gatewayErrors(ObjectMapper objectMapper, ObjectProvider<Tracer> tracer) {
        return new GatewayErrors(objectMapper, tracer.getIfAvailable(() -> Tracer.NOOP));
    }

    @Bean
    public GatewayExceptionHandler gatewayExceptionHandler(GatewayErrors errors) {
        return new GatewayExceptionHandler(errors);
    }

    @Bean
    public ClientIps clientIps(GatewayProperties properties) {
        return new ClientIps(properties.trustForwardedFor());
    }

    @Bean
    public TokenVerifier tokenVerifier(GatewayProperties properties) {
        return new TokenVerifier(properties.jwt());
    }

    @Bean
    public IdentityFilter identityFilter(TokenVerifier verifier, ClientIps clientIps, GatewayErrors errors,
                                         MeterRegistry meterRegistry) {
        return new IdentityFilter(verifier, clientIps, errors, meterRegistry);
    }

    /** The operations console (ADR-0011); on by default, {@code MKT_GATEWAY_CONSOLE_ENABLED=false} turns it off. */
    @Bean
    public ConsoleFilter consoleFilter(@Value("${mkt.gateway.console.enabled:true}") boolean enabled,
                                       GatewayErrors errors) {
        return new ConsoleFilter(enabled, errors);
    }

    @Bean
    public RedisRateLimiter marketingRateLimiter(ReactiveStringRedisTemplate redis, MeterRegistry meterRegistry,
                                             Clock clock) {
        return new RedisRateLimiter(redis, meterRegistry, clock);
    }

    @Bean
    public RateLimitFilter ipRateLimitFilter(GatewayProperties properties, RedisRateLimiter limiter,
                                             GatewayErrors errors, ClientIps clientIps) {
        return RateLimitFilter.beforeAuthentication(properties.rateLimits(), limiter, errors, clientIps);
    }

    @Bean
    public RateLimitFilter principalRateLimitFilter(GatewayProperties properties, RedisRateLimiter limiter,
                                                    GatewayErrors errors, ClientIps clientIps) {
        return RateLimitFilter.afterAuthentication(properties.rateLimits(), limiter, errors, clientIps);
    }
}
