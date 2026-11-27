package com.example.marketing.campaign.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal HTTP stand-in for audience-service's internal API ({@code /internal/v1/eligibility/check} and
 * {@code /internal/v1/audiences/{id}/references}), so integration tests exercise the real Feign clients,
 * timeouts and circuit breakers. The real endpoints are tested in audience-service.
 */
public final class AudienceStub {

    private static final HttpServer SERVER;
    private static volatile int status = 200;
    private static volatile String body = eligible();
    private static volatile long delayMillis;
    private static volatile int lockStatus = 503;
    private static volatile String lockBody = "{\"code\":90007,\"message\":\"down\"}";
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final List<String> RELEASED = new CopyOnWriteArrayList<>();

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
            write(exchange, status, body);
        });
        SERVER.createContext("/internal/v1/audiences", exchange -> {
            exchange.getRequestBody().readAllBytes();
            String path = exchange.getRequestURI().getPath();
            if ("DELETE".equals(exchange.getRequestMethod())) {
                // /internal/v1/audiences/{audienceId}/references/{refType}/{refId}
                RELEASED.add(path.substring(path.indexOf("/references/") + "/references/".length()));
                write(exchange, 200, "{\"code\":0,\"message\":\"OK\"}");
            } else {
                write(exchange, lockStatus, lockBody);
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

    /** Reference locks fail as if audience-service were down (the default). */
    public static void referencesUnavailable() {
        lockStatus = 503;
        lockBody = "{\"code\":90007,\"message\":\"down\"}";
    }

    /** Reference locks succeed with a STATIC snapshot. */
    public static void locksStaticSnapshot(long snapshotId) {
        lockStatus = 200;
        lockBody = "{\"code\":0,\"message\":\"OK\",\"data\":{\"audienceType\":\"STATIC\",\"versionNo\":null,"
                + "\"snapshotId\":\"" + snapshotId + "\"}}";
    }

    /** Reference locks succeed with a DYNAMIC version. */
    public static void locksDynamicVersion(int versionNo) {
        lockStatus = 200;
        lockBody = "{\"code\":0,\"message\":\"OK\",\"data\":{\"audienceType\":\"DYNAMIC\",\"versionNo\":" + versionNo
                + ",\"snapshotId\":null}}";
    }

    /** audience-service refuses the lock with a business error (e.g. 20011 audience disabled). */
    public static void rejectsLock(int httpStatus, int code, String message) {
        lockStatus = httpStatus;
        lockBody = "{\"code\":" + code + ",\"message\":\"" + message + "\"}";
    }

    /**
     * @return released references as {@code {refType}/{refId}}
     */
    public static List<String> released() {
        return RELEASED;
    }

    private static void respond(int newStatus, String newBody) {
        status = newStatus;
        body = newBody;
        delayMillis = 0;
    }

    private static void write(HttpExchange exchange, int httpStatus, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(httpStatus, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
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
