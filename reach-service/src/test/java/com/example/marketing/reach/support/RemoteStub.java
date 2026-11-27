package com.example.marketing.reach.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One JDK HTTP server standing in for audience-service, campaign-service and mock-service (members, contacts,
 * channel providers). Tests configure audiences and channel behaviour per message id; all state is static and
 * keyed by ids from {@link #newId()}, so test classes do not interfere.
 */
public final class RemoteStub {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicLong IDS = new AtomicLong(1L << 45);
    private static final HttpServer SERVER = start();

    /** audienceId → audience. */
    private static final Map<Long, Audience> AUDIENCES = new ConcurrentHashMap<>();
    /** snapshotId → members. */
    private static final Map<Long, List<Long>> SNAPSHOTS = new ConcurrentHashMap<>();
    /** snapshotId → status answered before COMPLETED (counts down). */
    private static final Map<Long, AtomicInteger> SNAPSHOT_PENDING_ROUNDS = new ConcurrentHashMap<>();
    private static final Set<Long> CAMPAIGNS = ConcurrentHashMap.newKeySet();
    private static final Set<Long> USERS_WITHOUT_CONTACT = ConcurrentHashMap.newKeySet();
    private static final Set<String> RELEASED = ConcurrentHashMap.newKeySet();
    /** recipient → provider failures (503) still to answer. */
    private static final Map<String, AtomicInteger> FAILURES = new ConcurrentHashMap<>();
    /** messageId → provider calls received. */
    private static final Map<Long, AtomicInteger> SENDS = new ConcurrentHashMap<>();
    private static final AtomicInteger SEND_LATENCY_MS = new AtomicInteger();

    private RemoteStub() {
    }

    public static String url() {
        return "http://localhost:" + SERVER.getAddress().getPort();
    }

    public static long newId() {
        return IDS.addAndGet(1_000_000);
    }

    /** A STATIC audience whose locked snapshot has these members. */
    public static long staticAudience(List<Long> members) {
        long audienceId = newId();
        long snapshotId = newId();
        SNAPSHOTS.put(snapshotId, List.copyOf(members));
        AUDIENCES.put(audienceId, new Audience("STATIC", null, snapshotId, members, 0));
        return audienceId;
    }

    /** A DYNAMIC audience; each task snapshot answers PENDING {@code pendingRounds} times first. */
    public static long dynamicAudience(List<Long> members, int pendingRounds) {
        long audienceId = newId();
        AUDIENCES.put(audienceId, new Audience("DYNAMIC", 3, null, members, pendingRounds));
        return audienceId;
    }

    public static long campaign() {
        long id = newId();
        CAMPAIGNS.add(id);
        return id;
    }

    public static void withoutContact(long userId) {
        USERS_WITHOUT_CONTACT.add(userId);
    }

    /** Push token of a user whose provider answer is 400 (invalid recipient). */
    public static String invalidTokenOf(long userId) {
        return "bad-" + userId;
    }

    public static boolean invalidToken(long userId) {
        return userId % 97 == 0;
    }

    /** The provider answers 503 to the next {@code times} sends to the user (push token). */
    public static void failNext(long userId, int times) {
        FAILURES.put("token-" + userId, new AtomicInteger(times));
    }

    public static int totalSends(java.util.Collection<Long> messageIds) {
        return messageIds.stream().mapToInt(RemoteStub::sends).sum();
    }

    public static void sendLatency(int millis) {
        SEND_LATENCY_MS.set(millis);
    }

    public static int sends(long messageId) {
        AtomicInteger count = SENDS.get(messageId);
        return count == null ? 0 : count.get();
    }

    public static boolean released(long audienceId, long taskId) {
        return RELEASED.contains(audienceId + "/REACH_TASK/" + taskId);
    }

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "remote-stub");
                t.setDaemon(true);
                return t;
            }));
            server.createContext("/", RemoteStub::handle);
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            JsonNode body = "POST".equals(method) ? JSON.readTree(exchange.getRequestBody().readAllBytes()) : null;
            String[] p = path.split("/");
            if ("/internal/v1/audiences/match".equals(path)) {
                Audience audience = AUDIENCES.get(body.get("audienceId").asLong());
                List<String> matched = new ArrayList<>();
                for (JsonNode id : body.get("userIds")) {
                    if (audience != null && audience.members().contains(id.asLong())) {
                        matched.add(id.asText());
                    }
                }
                reply(exchange, 200, ok(Map.of("matchedUserIds", matched)));
            } else if (path.startsWith("/internal/v1/audiences/") && path.contains("/references")) {
                Audience audience = AUDIENCES.get(Long.parseLong(p[4]));
                if (audience == null) {
                    reply(exchange, 404, error(20010, "Audience not found"));
                } else if ("DELETE".equals(method)) {
                    RELEASED.add(p[4] + "/" + p[6] + "/" + p[7]);
                    reply(exchange, 200, ok(null));
                } else {
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("audienceType", audience.type());
                    data.put("versionNo", audience.versionNo());
                    data.put("snapshotId", audience.snapshotId() == null ? null : audience.snapshotId().toString());
                    reply(exchange, 200, ok(data));
                }
            } else if ("/internal/v1/snapshots".equals(path)) {
                Audience audience = AUDIENCES.get(body.get("audienceId").asLong());
                long snapshotId = newId();
                SNAPSHOTS.put(snapshotId, audience.members());
                SNAPSHOT_PENDING_ROUNDS.put(snapshotId, new AtomicInteger(audience.pendingRounds()));
                reply(exchange, 200, ok(snapshot(snapshotId, "PENDING", 0)));
            } else if (path.startsWith("/internal/v1/snapshots/") && path.endsWith("/members")) {
                long snapshotId = Long.parseLong(p[4]);
                Map<String, String> query = query(exchange.getRequestURI());
                long after = query.get("cursor") == null ? Long.MIN_VALUE : Long.parseLong(query.get("cursor"));
                int size = Integer.parseInt(query.getOrDefault("size", "500"));
                List<Long> page = SNAPSHOTS.get(snapshotId).stream().sorted().filter(id -> id > after).limit(size)
                        .toList();
                boolean more = SNAPSHOTS.get(snapshotId).stream().anyMatch(id -> !page.isEmpty()
                        && id > page.get(page.size() - 1));
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("items", page.stream().map(String::valueOf).toList());
                data.put("nextCursor", more ? page.get(page.size() - 1).toString() : null);
                reply(exchange, 200, ok(data));
            } else if (path.startsWith("/internal/v1/snapshots/")) {
                long snapshotId = Long.parseLong(p[4]);
                AtomicInteger pending = SNAPSHOT_PENDING_ROUNDS.get(snapshotId);
                boolean done = pending == null || pending.getAndDecrement() <= 0;
                reply(exchange, 200, ok(snapshot(snapshotId, done ? "COMPLETED" : "PENDING",
                        done ? SNAPSHOTS.get(snapshotId).size() : 0)));
            } else if (path.startsWith("/internal/v1/campaigns/")) {
                long id = Long.parseLong(p[4]);
                if (CAMPAIGNS.contains(id)) {
                    reply(exchange, 200, ok(Map.of("id", Long.toString(id), "name", "campaign", "status",
                            "RUNNING")));
                } else {
                    reply(exchange, 404, error(10001, "Campaign not found"));
                }
            } else if ("/internal/v1/users/contacts".equals(path)) {
                List<Map<String, Object>> contacts = new ArrayList<>();
                for (JsonNode id : body.get("userIds")) {
                    long userId = id.asLong();
                    if (USERS_WITHOUT_CONTACT.contains(userId)) {
                        continue;
                    }
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("userId", Long.toString(userId));
                    c.put("nickname", "用戶" + (userId % 1000));
                    c.put("phone", "09" + String.format("%08d", userId % 100_000_000));
                    c.put("email", "u" + userId + "@example.com");
                    c.put("pushToken", invalidToken(userId) ? invalidTokenOf(userId) : "token-" + userId);
                    c.put("marketingConsentSms", true);
                    c.put("marketingConsentEmail", true);
                    contacts.add(c);
                }
                reply(exchange, 200, ok(contacts));
            } else if (path.startsWith("/internal/v1/channels/") && path.endsWith("/send")) {
                long messageId = body.get("messageId").asLong();
                SENDS.computeIfAbsent(messageId, id -> new AtomicInteger()).incrementAndGet();
                int latency = SEND_LATENCY_MS.get();
                if (latency > 0) {
                    Thread.sleep(latency);
                }
                AtomicInteger failures = FAILURES.get(body.get("recipient").asText());
                if (body.get("recipient").asText().startsWith("bad-")) {
                    reply(exchange, 400, error(90000, "invalid push token"));
                } else if (failures != null && failures.getAndDecrement() > 0) {
                    reply(exchange, 503, error(90007, "simulated failure"));
                } else {
                    reply(exchange, 200, ok(Map.of("providerMsgId", "p-" + messageId)));
                }
            } else {
                reply(exchange, 404, error(90003, "no stub for " + path));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            reply(exchange, 500, error(99999, "interrupted"));
        } catch (RuntimeException e) {
            reply(exchange, 500, error(99999, e.toString()));
        }
    }

    private static Map<String, Object> snapshot(long snapshotId, String status, int total) {
        return Map.of("snapshotId", Long.toString(snapshotId), "status", status, "totalCount", total);
    }

    private static Map<String, String> query(URI uri) {
        Map<String, String> query = new LinkedHashMap<>();
        if (uri.getRawQuery() != null) {
            for (String pair : uri.getRawQuery().split("&")) {
                String[] kv = pair.split("=", 2);
                query.put(kv[0], kv.length > 1 ? kv[1] : "");
            }
        }
        return query;
    }

    private static Map<String, Object> ok(Object data) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("message", "OK");
        body.put("data", data);
        return body;
    }

    private static Map<String, Object> error(int code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        return body;
    }

    private static void reply(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private record Audience(String type, Integer versionNo, Long snapshotId, List<Long> members,
                            int pendingRounds) {
    }
}
