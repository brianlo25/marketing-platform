package com.example.marketing.gateway.ratelimit;

import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.gateway.auth.Identity;
import com.example.marketing.gateway.auth.IdentityFilter;
import com.example.marketing.gateway.config.GatewayProperties.KeyType;
import com.example.marketing.gateway.config.GatewayProperties.RateLimit;
import com.example.marketing.gateway.web.ClientIps;
import com.example.marketing.gateway.web.GatewayErrors;
import java.util.List;
import java.util.Set;
import org.springframework.core.Ordered;
import org.springframework.http.server.PathContainer;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Applies the configured limits (PRD PLT-005, CMP-402): IP limits run before authentication so that unauthenticated
 * floods are cut early; user and admin limits run after it. Over the limit: 429 ({@code 90005}) with
 * {@code Retry-After: 1}.
 */
public class RateLimitFilter implements WebFilter, Ordered {

    private final List<CompiledRule> rules;
    private final RedisRateLimiter limiter;
    private final GatewayErrors errors;
    private final ClientIps clientIps;
    private final int order;

    private RateLimitFilter(List<RateLimit> rules, Set<KeyType> keys, RedisRateLimiter limiter,
                            GatewayErrors errors, ClientIps clientIps, int order) {
        this.clientIps = clientIps;
        this.rules = rules.stream().filter(r -> keys.contains(r.key())).map(CompiledRule::of).toList();
        this.limiter = limiter;
        this.errors = errors;
        this.order = order;
    }

    /** Limits by client IP, before {@link IdentityFilter}. */
    public static RateLimitFilter beforeAuthentication(List<RateLimit> rules, RedisRateLimiter limiter,
                                                       GatewayErrors errors, ClientIps clientIps) {
        return new RateLimitFilter(rules, Set.of(KeyType.IP), limiter, errors, clientIps,
                IdentityFilter.ORDER - 10);
    }

    /** Limits by user or admin, after {@link IdentityFilter}. */
    public static RateLimitFilter afterAuthentication(List<RateLimit> rules, RedisRateLimiter limiter,
                                                      GatewayErrors errors, ClientIps clientIps) {
        return new RateLimitFilter(rules, Set.of(KeyType.USER, KeyType.ADMIN), limiter, errors, clientIps,
                IdentityFilter.ORDER + 10);
    }

    @Override
    public int getOrder() {
        return order;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (rules.isEmpty()) {
            return chain.filter(exchange);
        }
        PathContainer path = exchange.getRequest().getPath().pathWithinApplication();
        String method = exchange.getRequest().getMethod().name();
        List<Mono<Boolean>> checks = rules.stream()
                .filter(rule -> rule.matches(path, method))
                .map(rule -> {
                    String value = keyValue(rule.rule().key(), exchange);
                    return value == null ? Mono.just(true)
                            : limiter.tryAcquire(rule.rule().name(), rule.rule().key(), value,
                            rule.rule().permitsPerSecond());
                })
                .toList();
        if (checks.isEmpty()) {
            return chain.filter(exchange);
        }
        return Flux.concat(checks).all(Boolean::booleanValue).flatMap(allowed -> {
            if (allowed) {
                return chain.filter(exchange);
            }
            exchange.getResponse().getHeaders().set("Retry-After", "1");
            return errors.write(exchange, CommonErrorCode.TOO_MANY_REQUESTS, null);
        });
    }

    private String keyValue(KeyType key, ServerWebExchange exchange) {
        Identity identity = Identity.of(exchange);
        return switch (key) {
            case IP -> clientIps.of(exchange.getRequest());
            case USER -> identity instanceof Identity.User user ? Long.toString(user.userId()) : null;
            case ADMIN -> identity instanceof Identity.Admin admin ? admin.adminId() : null;
        };
    }

    private record CompiledRule(RateLimit rule, List<PathPattern> patterns) {

        static CompiledRule of(RateLimit rule) {
            return new CompiledRule(rule, rule.paths().stream().map(PathPatternParser.defaultInstance::parse)
                    .toList());
        }

        boolean matches(PathContainer path, String method) {
            return (rule.methods().isEmpty() || rule.methods().contains(method))
                    && patterns.stream().anyMatch(p -> p.matches(path));
        }
    }
}
