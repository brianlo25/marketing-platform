package com.example.marketing.campaign.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal HTTP stand-in for audience-service's {@code /internal/v1/eligibility/check} (implemented in
 * audience-service), so integration tests exercise the real Feign client, timeouts and circuit breaker.
 */
public final class AudienceStub {

    private static final HttpServer SERVER;
    private static volatile int status = 200;
    private static volatile String body = eligible();
    private static volatile long delayMillis;
    private static final AtomicInteger CALLS = new AtomicInteger();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        SERVER.createContext("/internal/v1/eligibility/check", exchange -> {
            CALLS.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            pause(delayMillis);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        // concurrent handlers: a deliberately slow answer must not delay the next request
        SERVER.setExecutor(Executors.newCachedThreadPool());
        SERVER.start();
    }

    private AudienceStub() {
    }

    public static String url() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort();
    }

    public static void eligibleAll() {
        respond(200, eligible());
    }

    /**
     * Answers "eligible", but only after {@code millis}; used to check the client read timeout.
     */
    public static void eligibleAfter(long millis) {
        respond(200, eligible());
        delayMillis = millis;
    }

    public static void failRule(String rule) {
        respond(200, "{\"code\":0,\"message\":\"OK\",\"data\":{\"eligible\":false,\"failedRule\":\"" + rule + "\"}}");
    }

    public static void unavailable() {
        respond(503, "{\"code\":90007,\"message\":\"down\"}");
    }

    public static int calls() {
        return CALLS.get();
    }

    private static void respond(int newStatus, String newBody) {
        status = newStatus;
        body = newBody;
        delayMillis = 0;
    }

    private static void pause(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String eligible() {
        return "{\"code\":0,\"message\":\"OK\",\"data\":{\"eligible\":true,\"failedRule\":null}}";
    }
}
