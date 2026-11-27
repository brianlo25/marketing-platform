package com.example.marketing.gateway.web;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.error.ErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Writes gateway rejections in the platform format ({@code ApiResponse}, PRD PLT-001) with the trace id.
 */
public class GatewayErrors {

    private final ObjectMapper objectMapper;
    private final Tracer tracer;

    public GatewayErrors(ObjectMapper objectMapper, Tracer tracer) {
        this.objectMapper = objectMapper;
        this.tracer = tracer;
    }

    public Mono<Void> write(ServerWebExchange exchange, ErrorCode code, String message) {
        return Mono.defer(() -> {
            ServerHttpResponse response = exchange.getResponse();
            if (response.isCommitted()) {
                return Mono.empty();
            }
            ApiResponse<Void> base = ApiResponse.error(code, message, null);
            ApiResponse<Void> body = new ApiResponse<>(base.code(), base.message(), null,
                    base.traceId() != null ? base.traceId() : traceId());
            byte[] bytes;
            try {
                bytes = objectMapper.writeValueAsBytes(body);
            } catch (JsonProcessingException e) {
                bytes = ("{\"code\":" + code.code() + "}").getBytes(StandardCharsets.UTF_8);
            }
            response.setStatusCode(HttpStatus.valueOf(code.httpStatus()));
            response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
            return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
        });
    }

    private String traceId() {
        Span span = tracer.currentSpan();
        return span == null ? null : span.context().traceId();
    }
}
