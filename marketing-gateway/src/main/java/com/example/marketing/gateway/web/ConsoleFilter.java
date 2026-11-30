package com.example.marketing.gateway.web;

import com.example.marketing.common.error.CommonErrorCode;
import java.net.URI;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * The operations console (ADR-0011): static files under {@code classpath:/static/console/}, served by the gateway
 * so that the pages call the APIs from the same origin.
 * <ul>
 *   <li>{@code /console} and {@code /console/} redirect to {@code /console/index.html} (WebFlux has no directory
 *       index outside the root).</li>
 *   <li>Every console response carries a strict Content-Security-Policy: scripts only from this origin, no inline
 *       script, no framing. The pages keep admin tokens in {@code sessionStorage}, so script injection must not be
 *       possible.</li>
 *   <li>With {@code mkt.gateway.console.enabled=false} the paths answer 404.</li>
 * </ul>
 * The pages themselves need no token; every API call they make is authenticated by {@code IdentityFilter} like any
 * other client.
 */
public class ConsoleFilter implements WebFilter, Ordered {

    public static final int ORDER = -10;
    static final String PREFIX = "/console";
    static final String INDEX = PREFIX + "/index.html";
    static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; style-src 'self'; "
            + "img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'none'; form-action 'none'; "
            + "frame-ancestors 'none'";

    private final boolean enabled;
    private final GatewayErrors errors;

    public ConsoleFilter(boolean enabled, GatewayErrors errors) {
        this.enabled = enabled;
        this.errors = errors;
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        if (!path.equals(PREFIX) && !path.startsWith(PREFIX + "/")) {
            return chain.filter(exchange);
        }
        if (!enabled) {
            return errors.write(exchange, CommonErrorCode.NOT_FOUND, null);
        }
        ServerHttpResponse response = exchange.getResponse();
        if (path.equals(PREFIX) || path.equals(PREFIX + "/")) {
            response.setStatusCode(HttpStatus.FOUND);
            response.getHeaders().setLocation(URI.create(INDEX));
            return response.setComplete();
        }
        HttpHeaders headers = response.getHeaders();
        headers.set("Content-Security-Policy", CONTENT_SECURITY_POLICY);
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("X-Frame-Options", "DENY");
        headers.set("Referrer-Policy", "no-referrer");
        // small files that change with each release: always revalidate
        headers.setCacheControl("no-cache");
        return chain.filter(exchange);
    }
}
