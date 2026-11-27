package com.example.marketing.audience.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * HTTP stand-in for mock-service {@code GET /internal/v1/users} (the real endpoint is tested in mock-service):
 * serves the users given to {@link #serve} in id order with cursor pagination.
 */
public final class MockUserStub {

    private static final HttpServer SERVER;
    private static final List<User> USERS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger FAILURES_LEFT = new AtomicInteger();
    private static final AtomicInteger CALLS = new AtomicInteger();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        SERVER.createContext("/internal/v1/users", exchange -> {
            CALLS.incrementAndGet();
            Map<String, String> query = query(exchange.getRequestURI().getRawQuery());
            String json;
            int status = 200;
            if (FAILURES_LEFT.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                status = 500;
                json = "{\"code\":99999,\"message\":\"boom\"}";
            } else {
                long after = query.get("cursor") == null ? 0 : Long.parseLong(query.get("cursor"));
                int size = Integer.parseInt(query.getOrDefault("size", "500"));
                List<User> page = new ArrayList<>();
                boolean more = false;
                for (User user : USERS.stream().sorted((a, b) -> Long.compare(a.id(), b.id())).toList()) {
                    if (user.id() <= after) {
                        continue;
                    }
                    if (page.size() == size) {
                        more = true;
                        break;
                    }
                    page.add(user);
                }
                StringBuilder items = new StringBuilder();
                for (User u : page) {
                    if (!items.isEmpty()) {
                        items.append(',');
                    }
                    items.append("{\"userId\":\"").append(u.id()).append("\",\"registerAt\":\"").append(u.registerAt())
                            .append("\",\"memberLevel\":\"").append(u.memberLevel()).append("\",\"gender\":\"F\",")
                            .append("\"birthDate\":null,\"city\":\"").append(u.city()).append("\",\"updatedAt\":\"")
                            .append(u.updatedAt()).append("\"}");
                }
                String next = more ? "\"" + page.get(page.size() - 1).id() + "\"" : "null";
                json = "{\"code\":0,\"message\":\"OK\",\"data\":{\"items\":[" + items + "],\"nextCursor\":" + next
                        + "}}";
            }
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        SERVER.setExecutor(Executors.newCachedThreadPool());
        SERVER.start();
    }

    private MockUserStub() {
    }

    public static String url() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort();
    }

    public static void serve(List<User> users) {
        USERS.clear();
        USERS.addAll(users);
        FAILURES_LEFT.set(0);
        CALLS.set(0);
    }

    /** The next {@code count} calls answer HTTP 500. */
    public static void failNext(int count) {
        FAILURES_LEFT.set(count);
    }

    public static int calls() {
        return CALLS.get();
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> result = new HashMap<>();
        if (raw == null) {
            return result;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                result.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return result;
    }

    /**
     * @param registerAt / updatedAt ISO-8601 with offset
     */
    public record User(long id, String memberLevel, String city, String registerAt, String updatedAt) {
    }
}
