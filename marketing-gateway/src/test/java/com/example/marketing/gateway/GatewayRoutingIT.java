package com.example.marketing.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.gateway.config.GatewayProperties.KeyType;
import com.example.marketing.gateway.ratelimit.RedisRateLimiter;
import com.example.marketing.gateway.support.GatewayTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Gateway behaviour (PRD PLT-003～005, CMP-402; docs/design/01-architecture.md section 6): authentication with two
 * kinds of tokens, identity headers taken only from the token, the route table with the service-scoped rewrites,
 * {@code /internal/**} refused, and the Redis rate limits.
 */
class GatewayRoutingIT extends GatewayTestBase {

    @Autowired
    private WebTestClient web;
    @Autowired
    private ReactiveStringRedisTemplate redis;
    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void requestsNeedTheRightKindOfToken() throws Exception {
        assertRejected(call(HttpMethod.GET, "/api/v1/admin/campaigns", null, h -> { }), 401, 90001);
        assertRejected(call(HttpMethod.GET, "/api/v1/admin/campaigns", "not-a-jwt", h -> { }), 401, 90001);
        assertRejected(call(HttpMethod.GET, "/api/v1/admin/campaigns", appToken(7, null), h -> { }), 401, 90001);
        assertRejected(call(HttpMethod.GET, "/api/v1/app/coupons", adminToken("alice", "ADMIN"), h -> { }), 401,
                90001);
        String expired = token(ADMIN_SECRET, "mkt-admin", "alice", Map.of("role", "ADMIN"), Duration.ofMinutes(-5));
        assertRejected(call(HttpMethod.GET, "/api/v1/admin/campaigns", expired, h -> { }), 401, 90001);
        String wrongIssuer = token(ADMIN_SECRET, "mkt-app", "alice", Map.of("role", "ADMIN"), Duration.ofMinutes(5));
        assertRejected(call(HttpMethod.GET, "/api/v1/admin/campaigns", wrongIssuer, h -> { }), 401, 90001);
        String noRole = token(ADMIN_SECRET, "mkt-admin", "alice", Map.of(), Duration.ofMinutes(5));
        assertRejected(call(HttpMethod.GET, "/api/v1/admin/campaigns", noRole, h -> { }), 401, 90001);
        String badUser = token(APP_SECRET, "mkt-app", "abc", Map.of(), Duration.ofMinutes(5));
        assertRejected(call(HttpMethod.GET, "/api/v1/app/coupons", badUser, h -> { }), 401, 90001);

        JsonNode body = json(call(HttpMethod.GET, "/api/v1/admin/campaigns", null, h -> { }));
        assertThat(body.path("traceId").asText()).as("rejections carry the trace id").isNotBlank();
    }

    @Test
    void identityHeadersComeOnlyFromTheToken() throws Exception {
        JsonNode admin = forwarded(call(HttpMethod.GET, "/api/v1/admin/campaigns?status=RUNNING&size=5",
                adminToken("alice", "OPERATOR"), h -> {
                    h.set("X-Admin-Role", "ADMIN");
                    h.set("X-User-Id", "999");
                    h.set("X-Client-Ip", "1.2.3.4");
                }));
        assertThat(admin.path("service").asText()).isEqualTo("campaign-service");
        assertThat(admin.path("path").asText()).isEqualTo("/api/v1/admin/campaigns");
        assertThat(admin.path("query").asText()).isEqualTo("status=RUNNING&size=5");
        JsonNode adminHeaders = admin.path("headers");
        assertThat(adminHeaders.path("x-admin-id").asText()).isEqualTo("alice");
        assertThat(adminHeaders.path("x-admin-role").asText()).as("not the spoofed ADMIN").isEqualTo("OPERATOR");
        assertThat(adminHeaders.has("x-user-id")).isFalse();
        assertThat(adminHeaders.has("authorization")).as("the token stays at the edge").isFalse();
        assertThat(adminHeaders.path("x-client-ip").asText()).isNotEqualTo("1.2.3.4");

        long userId = 1_000_000L + ThreadLocalRandom.current().nextInt(1_000_000);
        JsonNode app = forwarded(call(HttpMethod.POST, "/api/v1/app/campaigns/88/participations",
                appToken(userId, "dev-42"), h -> {
                    h.set("X-Forwarded-For", "203.0.113.7, 10.0.0.1");
                    h.set("X-Admin-Id", "mallory");
                    h.set("X-Admin-Role", "ADMIN");
                    h.set("Idempotency-Key", "k-12345678");
                }));
        JsonNode appHeaders = app.path("headers");
        assertThat(app.path("path").asText()).isEqualTo("/api/v1/app/campaigns/88/participations");
        assertThat(appHeaders.path("x-user-id").asText()).isEqualTo(Long.toString(userId));
        assertThat(appHeaders.path("x-device-id").asText()).isEqualTo("dev-42");
        assertThat(appHeaders.path("x-client-ip").asText()).as("first X-Forwarded-For entry")
                .isEqualTo("203.0.113.7");
        assertThat(appHeaders.path("idempotency-key").asText()).isEqualTo("k-12345678");
        assertThat(appHeaders.has("x-admin-id")).isFalse();
        assertThat(appHeaders.has("x-admin-role")).isFalse();

        JsonNode device = forwarded(call(HttpMethod.GET, "/api/v1/app/coupons", appToken(userId + 1, null),
                h -> h.set("X-Device-Id", "dev-header")));
        assertThat(device.path("headers").path("x-device-id").asText()).as("no did claim: the client's device id")
                .isEqualTo("dev-header");
    }

    @Test
    void theTraceOfTheCallerReachesTheServices() throws Exception {
        // PRD PLT-008: the same trace id at the gateway and in the service it calls
        String traceId = java.util.UUID.randomUUID().toString().replace("-", "");
        String traceparent = "00-" + traceId + "-" + traceId.substring(16) + "-01";
        JsonNode forwarded = forwarded(call(HttpMethod.GET, "/api/v1/admin/campaigns",
                adminToken("alice", "OPERATOR"), h -> h.set("traceparent", traceparent)));
        assertThat(forwarded.path("headers").path("traceparent").asText()).startsWith("00-" + traceId + "-");

        JsonNode rejected = json(call(HttpMethod.GET, "/api/v1/admin/campaigns", null,
                h -> h.set("traceparent", traceparent)));
        assertThat(rejected.path("traceId").asText()).isEqualTo(traceId);
    }

    @Test
    void routesReachTheirServices() throws Exception {
        String admin = adminToken("root", "ADMIN");
        String app = appToken(2_000_001L, null);
        assertRoute(admin, "/api/v1/admin/campaigns/1/stats", "campaign-service",
                "/api/v1/admin/campaigns/1/stats");
        assertRoute(admin, "/api/v1/admin/blacklist", "campaign-service", "/api/v1/admin/blacklist");
        assertRoute(admin, "/api/v1/admin/audiences/3/estimate", "audience-service",
                "/api/v1/admin/audiences/3/estimate");
        assertRoute(admin, "/api/v1/admin/users/5/tags", "audience-service", "/api/v1/admin/users/5/tags");
        assertRoute(admin, "/api/v1/admin/audiences/import", "audience-service", "/api/v1/admin/audiences/import");
        assertRoute(admin, "/api/v1/admin/reach-tasks/9/report", "reach-service",
                "/api/v1/admin/reach-tasks/9/report");
        assertRoute(admin, "/api/v1/admin/reach-records/summary", "reach-service",
                "/api/v1/admin/reach-records/summary");
        assertRoute(admin, "/api/v1/admin/frequency/users/5", "reach-service", "/api/v1/admin/frequency/users/5");
        assertRoute(app, "/api/v1/app/inbox", "reach-service", "/api/v1/app/inbox");
        assertRoute(app, "/api/v1/app/reach/subscriptions", "reach-service", "/api/v1/app/reach/subscriptions");
        assertRoute(app, "/api/v1/app/participations", "campaign-service", "/api/v1/app/participations");
        // service-scoped platform APIs are rewritten
        assertRoute(admin, "/api/v1/admin/dlq/reach/messages", "reach-service", "/api/v1/admin/dlq/messages");
        assertRoute(admin, "/api/v1/admin/audit-logs/campaign", "campaign-service", "/api/v1/admin/audit-logs");
        assertRoute(admin, "/api/v1/admin/es/audience/indices", "audience-service", "/api/v1/admin/es/indices");
        assertRoute(admin, "/api/v1/admin/es/reach/rebuild-jobs/7", "reach-service",
                "/api/v1/admin/es/rebuild-jobs/7");
        assertRoute(null, "/mock/v1/users/1", "mock-service", "/mock/v1/users/1");

        assertRejected(call(HttpMethod.GET, "/internal/v1/users/contacts", admin, h -> { }), 404, 90003);
        assertRejected(call(HttpMethod.POST, "/internal/v1/eligibility", app, h -> { }), 404, 90003);
        assertThat(call(HttpMethod.GET, "/api/v1/admin/nothing-here", admin, h -> { }).getStatus().value())
                .isEqualTo(404);
    }

    @Test
    void requestsOverTheLimitsAreRejected() throws Exception {
        // CMP-402: one IP, many users → the IP limit (20/s) applies
        String ip = "198.51.100." + ThreadLocalRandom.current().nextInt(1, 250);
        List<Integer> byIp = concurrently(60, i -> call(HttpMethod.POST, "/api/v1/app/campaigns/1/participations",
                appToken(3_000_000L + i, null), h -> h.set("X-Forwarded-For", ip)).getStatus().value());
        assertThat(byIp).contains(200, 429);
        assertThat(byIp.stream().filter(s -> s == 200).count()).isGreaterThanOrEqualTo(20);
        assertThat(call(HttpMethod.POST, "/api/v1/app/campaigns/1/participations", appToken(3_100_000L, null),
                h -> h.set("X-Forwarded-For", "192.0.2.77")).getStatus().value()).as("another IP").isEqualTo(200);

        // one user, many IPs → the user limit (20/s)
        String user = appToken(4_000_000L + ThreadLocalRandom.current().nextInt(100_000), null);
        List<Integer> byUser = concurrently(60, i -> call(HttpMethod.GET, "/api/v1/app/coupons", user,
                h -> h.set("X-Forwarded-For", "10.1.0." + (i + 1))).getStatus().value());
        assertThat(byUser).contains(200, 429);

        EntityExchangeResult<byte[]> limited = null;
        for (int i = 0; i < 40 && limited == null; i++) {
            EntityExchangeResult<byte[]> result = call(HttpMethod.GET, "/api/v1/app/coupons", user, h -> { });
            if (result.getStatus().value() == 429) {
                limited = result;
            }
        }
        assertThat(limited).isNotNull();
        assertRejected(limited, 429, 90005);
        assertThat(limited.getResponseHeaders().getFirst("Retry-After")).isEqualTo("1");
    }

    @Test
    void theLimiterAllowsExactlyThePermitsOfOneSecond() {
        Instant second = Instant.parse("2026-11-28T00:00:00Z")
                .plusSeconds(ThreadLocalRandom.current().nextInt(1, 1 << 20));
        RedisRateLimiter limiter = new RedisRateLimiter(redis, new SimpleMeterRegistry(),
                Clock.fixed(second, ZoneOffset.UTC));
        long allowed = 0;
        for (int i = 0; i < 30; i++) {
            if (Boolean.TRUE.equals(limiter.tryAcquire("test", KeyType.IP, "203.0.113.9", 20).block())) {
                allowed++;
            }
        }
        assertThat(allowed).isEqualTo(20);
        String key = RedisRateLimiter.key("test", KeyType.IP, "203.0.113.9", second.getEpochSecond());
        assertThat(key).startsWith("mkt:gateway:rate:");
        assertThat(redis.getExpire(key).block()).as("every key has a TTL").isPositive()
                .isLessThanOrEqualTo(Duration.ofSeconds(2));
    }

    // ------------------------------------------------------------------ helpers

    private EntityExchangeResult<byte[]> call(HttpMethod method, String uri, String token,
                                              Consumer<HttpHeaders> headers) {
        return web.method(method).uri(uri).headers(h -> {
            if (token != null) {
                h.setBearerAuth(token);
            }
            headers.accept(h);
        }).exchange().expectBody().returnResult();
    }

    private void assertRoute(String token, String path, String service, String forwardedPath) throws Exception {
        JsonNode forwarded = forwarded(call(HttpMethod.GET, path, token, h -> { }));
        assertThat(forwarded.path("service").asText()).as(path).isEqualTo(service);
        assertThat(forwarded.path("path").asText()).as(path).isEqualTo(forwardedPath);
    }

    private JsonNode forwarded(EntityExchangeResult<byte[]> result) throws Exception {
        assertThat(result.getStatus().value()).as(new String(result.getResponseBodyContent() == null ? new byte[0]
                : result.getResponseBodyContent())).isEqualTo(200);
        return json(result).path("data");
    }

    private JsonNode json(EntityExchangeResult<byte[]> result) throws Exception {
        return objectMapper.readTree(result.getResponseBodyContent());
    }

    private void assertRejected(EntityExchangeResult<byte[]> result, int status, int code) throws Exception {
        assertThat(result.getStatus().value()).isEqualTo(status);
        assertThat(json(result).path("code").asInt()).isEqualTo(code);
    }

    private static List<Integer> concurrently(int count, java.util.function.IntFunction<Integer> call)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int n = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.apply(n);
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }
}
