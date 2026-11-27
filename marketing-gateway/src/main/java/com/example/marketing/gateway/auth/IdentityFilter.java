package com.example.marketing.gateway.auth;

import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.security.IdentityHeaders;
import com.example.marketing.gateway.web.ClientIps;
import com.example.marketing.gateway.web.GatewayErrors;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Authentication at the edge (PRD PLT-003, PLT-004; docs/design/01-architecture.md section 6):
 * <ol>
 *   <li>{@code /internal/**} is never forwarded: 404.</li>
 *   <li>Identity headers sent by the client are removed from every request.</li>
 *   <li>{@code /api/v1/admin/**} needs an admin token, {@code /api/v1/app/**} an app token; otherwise 401
 *       ({@code 90001}). Roles are checked by the services ({@code @RequireRole}).</li>
 *   <li>The verified identity is passed on as {@code X-Admin-Id} / {@code X-Admin-Role} or {@code X-User-Id} /
 *       {@code X-Device-Id}, and the client IP as {@code X-Client-Ip}.</li>
 * </ol>
 */
public class IdentityFilter implements WebFilter, Ordered {

    public static final int ORDER = 0;
    static final String ADMIN_PREFIX = "/api/v1/admin/";
    static final String APP_PREFIX = "/api/v1/app/";
    static final String INTERNAL_PREFIX = "/internal/";
    private static final String BEARER = "Bearer ";
    private static final List<String> STRIPPED = List.of(IdentityHeaders.ADMIN_ID, IdentityHeaders.ADMIN_ROLE,
            IdentityHeaders.USER_ID, IdentityHeaders.CLIENT_IP);
    private static final Logger log = LoggerFactory.getLogger(IdentityFilter.class);

    private final TokenVerifier verifier;
    private final ClientIps clientIps;
    private final GatewayErrors errors;
    private final MeterRegistry meterRegistry;

    public IdentityFilter(TokenVerifier verifier, ClientIps clientIps, GatewayErrors errors,
                          MeterRegistry meterRegistry) {
        this.verifier = verifier;
        this.clientIps = clientIps;
        this.errors = errors;
        this.meterRegistry = meterRegistry;
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        if (path.startsWith(INTERNAL_PREFIX) || path.equals("/internal")) {
            return errors.write(exchange, CommonErrorCode.NOT_FOUND, null);
        }
        String clientIp = clientIps.of(exchange.getRequest());
        exchange.getAttributes().put(Identity.CLIENT_IP_ATTRIBUTE, clientIp);
        if (path.startsWith(ADMIN_PREFIX)) {
            return authenticate(exchange, chain, clientIp, verifier.admin(token(exchange)).cast(Identity.class),
                    "admin");
        }
        if (path.startsWith(APP_PREFIX)) {
            return authenticate(exchange, chain, clientIp, verifier.app(token(exchange)).cast(Identity.class),
                    "app");
        }
        return chain.filter(forward(exchange, null, clientIp));
    }

    private Mono<Void> authenticate(ServerWebExchange exchange, WebFilterChain chain, String clientIp,
                                    Mono<Identity> identity, String kind) {
        return identity
                .map(verified -> {
                    exchange.getAttributes().put(Identity.ATTRIBUTE, verified);
                    return forward(exchange, verified, clientIp);
                })
                .onErrorResume(e -> {
                    // a missing token is common; the reason of a bad one helps when debugging, without the token
                    log.debug("Rejected {} request to {}: {}", kind, exchange.getRequest().getPath(), e.toString());
                    meterRegistry.counter("mkt_gateway_auth_rejected_total", "kind", kind).increment();
                    return errors.write(exchange, CommonErrorCode.UNAUTHORIZED, "A valid " + kind + " token is "
                            + "required").then(Mono.<ServerWebExchange>empty());
                })
                .flatMap(chain::filter);
    }

    private static String token(ServerWebExchange exchange) {
        String header = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            // an empty token fails verification like any malformed one
            return "";
        }
        return header.substring(BEARER.length()).trim();
    }

    private static ServerWebExchange forward(ServerWebExchange exchange, Identity identity, String clientIp) {
        ServerHttpRequest request = exchange.getRequest().mutate().headers(headers -> {
            STRIPPED.forEach(headers::remove);
            headers.remove(HttpHeaders.AUTHORIZATION);
            if (clientIp != null) {
                headers.set(IdentityHeaders.CLIENT_IP, clientIp);
            }
            if (identity instanceof Identity.Admin admin) {
                headers.set(IdentityHeaders.ADMIN_ID, admin.adminId());
                headers.set(IdentityHeaders.ADMIN_ROLE, admin.role().name());
            } else if (identity instanceof Identity.User user) {
                headers.set(IdentityHeaders.USER_ID, Long.toString(user.userId()));
                if (user.deviceId() != null && !user.deviceId().isBlank()) {
                    headers.set(IdentityHeaders.DEVICE_ID, user.deviceId());
                }
            }
        }).build();
        return exchange.mutate().request(request).build();
    }
}
