package com.example.marketing.gateway.web;

import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.error.ErrorCode;
import java.net.ConnectException;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Failures of the gateway itself in the platform format (PRD PLT-001) instead of Spring's default error body: a
 * service that cannot be reached or does not answer in time is {@code 503} ({@code 90007}, retry later), an unknown
 * path {@code 404} ({@code 90003}), anything else {@code 500} ({@code 99999}). Runs before Spring Boot's default
 * handler (order -1).
 */
@Order(-2)
public class GatewayExceptionHandler implements ErrorWebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayExceptionHandler.class);

    private final GatewayErrors errors;

    public GatewayExceptionHandler(GatewayErrors errors) {
        this.errors = errors;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable failure) {
        ErrorCode code = classify(failure);
        if (code == CommonErrorCode.INTERNAL_ERROR) {
            log.error("Gateway failure for {} {}", exchange.getRequest().getMethod(),
                    exchange.getRequest().getPath(), failure);
        } else {
            log.warn("Gateway {} for {} {}: {}", code.httpStatus(), exchange.getRequest().getMethod(),
                    exchange.getRequest().getPath(), failure.toString());
        }
        return errors.write(exchange, code, null);
    }

    static ErrorCode classify(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof ConnectException || t instanceof TimeoutException) {
                return CommonErrorCode.DEPENDENCY_UNAVAILABLE;
            }
            if (t instanceof ResponseStatusException status) {
                HttpStatus http = HttpStatus.resolve(status.getStatusCode().value());
                if (http == HttpStatus.NOT_FOUND) {
                    return CommonErrorCode.NOT_FOUND;
                }
                if (http == HttpStatus.SERVICE_UNAVAILABLE || http == HttpStatus.GATEWAY_TIMEOUT
                        || http == HttpStatus.BAD_GATEWAY) {
                    // no instance available, or the response timeout of the route
                    return CommonErrorCode.DEPENDENCY_UNAVAILABLE;
                }
                if (http == HttpStatus.METHOD_NOT_ALLOWED) {
                    return CommonErrorCode.METHOD_NOT_ALLOWED;
                }
                if (http != null && http.is4xxClientError()) {
                    return CommonErrorCode.BAD_REQUEST;
                }
            }
        }
        return CommonErrorCode.INTERNAL_ERROR;
    }
}
