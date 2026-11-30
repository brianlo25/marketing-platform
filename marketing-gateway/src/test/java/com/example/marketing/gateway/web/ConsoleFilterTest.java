package com.example.marketing.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Tracer;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * ADR-0011: the console paths get the redirect and the security headers; other paths are untouched; a disabled
 * console answers 404.
 */
class ConsoleFilterTest {

    private final GatewayErrors errors = new GatewayErrors(new ObjectMapper(), Tracer.NOOP);

    @Test
    void theConsoleRootRedirectsToTheIndexPage() {
        for (String path : new String[]{"/console", "/console/"}) {
            MockServerWebExchange exchange = exchange(path);
            AtomicBoolean passed = new AtomicBoolean();
            new ConsoleFilter(true, errors).filter(exchange, chain(passed)).block();
            assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(302);
            assertThat(exchange.getResponse().getHeaders().getLocation()).hasToString("/console/index.html");
            assertThat(passed).as("answered by the filter").isFalse();
        }
    }

    @Test
    void consoleFilesCarryAStrictContentSecurityPolicy() {
        MockServerWebExchange exchange = exchange("/console/js/app.js");
        AtomicBoolean passed = new AtomicBoolean();
        new ConsoleFilter(true, errors).filter(exchange, chain(passed)).block();
        assertThat(passed).isTrue();
        var headers = exchange.getResponse().getHeaders();
        assertThat(headers.getFirst("Content-Security-Policy"))
                .contains("script-src 'self'", "frame-ancestors 'none'", "connect-src 'self'")
                .doesNotContain("unsafe-inline", "unsafe-eval");
        assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(headers.getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(headers.getCacheControl()).isEqualTo("no-cache");
    }

    @Test
    void otherPathsAreNotTouched() {
        for (String path : new String[]{"/api/v1/admin/campaigns", "/consoles", "/mock/v1/tokens/admin"}) {
            MockServerWebExchange exchange = exchange(path);
            AtomicBoolean passed = new AtomicBoolean();
            new ConsoleFilter(true, errors).filter(exchange, chain(passed)).block();
            assertThat(passed).as(path).isTrue();
            assertThat(exchange.getResponse().getHeaders().containsKey("Content-Security-Policy")).as(path).isFalse();
        }
    }

    @Test
    void aDisabledConsoleIsNotFound() {
        MockServerWebExchange exchange = exchange("/console/index.html");
        AtomicBoolean passed = new AtomicBoolean();
        new ConsoleFilter(false, errors).filter(exchange, chain(passed)).block();
        assertThat(passed).isFalse();
        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(404);
        assertThat(exchange.getResponse().getBodyAsString().block()).contains("90003");
    }

    private static MockServerWebExchange exchange(String path) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(path));
    }

    private static WebFilterChain chain(AtomicBoolean passed) {
        return exchange -> {
            passed.set(true);
            return Mono.empty();
        };
    }
}
