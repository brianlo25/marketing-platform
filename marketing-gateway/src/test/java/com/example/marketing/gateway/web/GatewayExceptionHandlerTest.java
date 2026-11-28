package com.example.marketing.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Tracer;
import java.net.ConnectException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;

/**
 * PRD PLT-001: gateway failures answer in the platform format.
 */
class GatewayExceptionHandlerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GatewayExceptionHandler handler = new GatewayExceptionHandler(
            new GatewayErrors(objectMapper, Tracer.NOOP));

    @Test
    void anUnreachableOrSlowServiceIsDependencyUnavailable() throws Exception {
        assertResponse(new RuntimeException("wrapped", new ConnectException("Connection refused")), 503, 90007);
        assertResponse(new TimeoutException("response timeout"), 503, 90007);
        assertResponse(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "no instance"), 503, 90007);
        assertResponse(new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT), 503, 90007);
    }

    @Test
    void otherFailuresKeepTheirMeaning() throws Exception {
        assertResponse(new ResponseStatusException(HttpStatus.NOT_FOUND), 404, 90003);
        assertResponse(new ResponseStatusException(HttpStatus.METHOD_NOT_ALLOWED), 405, 90004);
        assertResponse(new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE), 400, 90000);
        assertResponse(new IllegalStateException("bug"), 500, 99999);
    }

    private void assertResponse(Throwable failure, int status, int code) throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/admin/x"));
        handler.handle(exchange, failure).block();
        assertThat(exchange.getResponse().getStatusCode().value()).as(failure.toString()).isEqualTo(status);
        JsonNode body = objectMapper.readTree(exchange.getResponse().getBodyAsString().block());
        assertThat(body.path("code").asInt()).isEqualTo(code);
    }
}
