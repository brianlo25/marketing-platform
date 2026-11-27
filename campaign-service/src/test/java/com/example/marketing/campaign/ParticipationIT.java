package com.example.marketing.campaign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.campaign.infrastructure.redis.RedisKeys;
import com.example.marketing.campaign.support.AdminApi;
import com.example.marketing.campaign.support.AdminApi.Response;
import com.example.marketing.campaign.support.AudienceStub;
import com.example.marketing.campaign.support.IntegrationTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Participation end to end with Redis Lua, the transactional message, persistence and coupon grant
 * (PRD CMP-301~304, 401, 403, 404, 6.2, 6.4, 6.5), including the oversell test (CLAUDE.md 6.1).
 */
class ParticipationIT extends IntegrationTestBase {

    private static final AtomicLong USER_IDS = new AtomicLong(ThreadLocalRandom.current().nextLong(1L << 40,
            1L << 50));

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;

    private AdminApi api;

    @BeforeEach
    void setUp() {
        api = new AdminApi(rest);
        AudienceStub.eligibleAll();
    }

    @AfterEach
    void tearDown() {
        AudienceStub.eligibleAll();
    }

    static long newUser() {
        return USER_IDS.incrementAndGet();
    }

    static String key() {
        return "k-" + UUID.randomUUID();
    }

    /**
     * Running coupon-claim campaign without thresholds.
     */
    private Map<String, Object> couponClaim(int stock, int limitTotal) {
        Instant now = Instant.now();
        Map<String, Object> request = new LinkedHashMap<>(AdminApi.couponClaim("part-" + UUID.randomUUID(),
                now.minus(Duration.ofMinutes(1)), now.plus(Duration.ofHours(1))));
        request.put("eligibility", Map.of("newCustomerOnly", false));
        request.put("budgetAmount", null);
        request.put("limits", Map.of("total", limitTotal));
        @SuppressWarnings("unchecked")
        Map<String, Object> prize = new LinkedHashMap<>(((List<Map<String, Object>>) request.get("prizes")).get(0));
        prize.put("stockTotal", stock);
        request.put("prizes", List.of(prize));
        return request;
    }

    private static void nextSecond() {
        long second = Instant.now().getEpochSecond();
        await().atMost(Duration.ofSeconds(2)).pollInterval(Duration.ofMillis(20))
                .until(() -> Instant.now().getEpochSecond() > second);
    }

    private Integer count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void winIsPersistedAndCouponLandsInTheWallet() {
        long campaignId = api.publish(couponClaim(5, 1));
        long user = newUser();
        String key = key();

        Response first = api.participate(campaignId, user, key);
        assertThat(first.status()).as(first.toString()).isEqualTo(200);
        assertThat(first.<String>read("$.data.result")).isEqualTo("WIN");
        assertThat(first.<String>read("$.data.rewardStatus")).isEqualTo("PENDING");
        assertThat(first.<Integer>read("$.data.remainingTotal")).isZero();
        assertThat(first.<String>read("$.data.prize.couponType")).isEqualTo("FIXED_AMOUNT");
        String participationId = first.read("$.data.participationId");

        Response replay = api.participate(campaignId, user, key);
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.<String>read("$.data.participationId")).isEqualTo(participationId);

        Response limited = api.participate(campaignId, user, key());
        assertThat(limited.status()).isEqualTo(409);
        assertThat(limited.code()).isEqualTo(11008);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Response wallet = api.app(HttpMethod.GET, "/api/v1/app/coupons", user, null, null);
            assertThat(wallet.<List<Object>>read("$.data.items")).hasSize(1);
            assertThat(wallet.<String>read("$.data.items[0].participationId")).isEqualTo(participationId);
            assertThat(wallet.<String>read("$.data.items[0].status")).isEqualTo("AVAILABLE");
        });
        assertThat(jdbc.queryForObject("SELECT grant_status FROM participation WHERE id = ?", String.class,
                Long.parseLong(participationId))).isEqualTo("GRANTED");
        assertThat(redis.opsForHash().size(RedisKeys.journal(campaignId))).as("journal cleared after persist")
                .isZero();
        assertThat(redis.opsForValue().get(RedisKeys.stock(campaignId,
                jdbc.queryForObject("SELECT id FROM campaign_prize WHERE campaign_id = ?", Long.class, campaignId))))
                .isEqualTo("4");

        Response mine = api.app(HttpMethod.GET, "/api/v1/app/participations?campaignId=" + campaignId, user, null,
                null);
        assertThat(mine.<List<String>>read("$.data.items[*].result")).containsExactly("WIN");

        Response info = api.app(HttpMethod.GET, "/api/v1/app/campaigns/" + campaignId, user, null, null);
        assertThat(info.<Integer>read("$.data.remainingTotal")).isZero();
        assertThat(info.<Boolean>read("$.data.prizes[0].available")).isTrue();
    }

    @Test
    void thousandConcurrentRequestsNeverOversell() throws Exception {
        int stock = 100;
        int requests = 1000;
        long campaignId = api.publish(couponClaim(stock, 1));
        ExecutorService executor = Executors.newFixedThreadPool(64);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Response>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < requests; i++) {
                long user = newUser();
                futures.add(executor.submit(() -> {
                    start.await();
                    return api.participate(campaignId, user, key());
                }));
            }
            start.countDown();
            int wins = 0;
            int soldOut = 0;
            for (Future<Response> future : futures) {
                Response response = future.get(120, TimeUnit.SECONDS);
                if (response.status() == 200) {
                    wins++;
                } else {
                    assertThat(response.code()).as(response.toString()).isEqualTo(11010);
                    soldOut++;
                }
            }
            assertThat(wins).isEqualTo(stock);
            assertThat(soldOut).isEqualTo(requests - stock);
        } finally {
            executor.shutdownNow();
        }

        long prizeId = jdbc.queryForObject("SELECT id FROM campaign_prize WHERE campaign_id = ?", Long.class,
                campaignId);
        assertThat(redis.opsForValue().get(RedisKeys.stock(campaignId, prizeId))).isEqualTo("0");
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertThat(count("SELECT COUNT(*) FROM participation WHERE campaign_id = ?", campaignId)).isEqualTo(stock);
            assertThat(count("SELECT COUNT(*) FROM user_coupon WHERE campaign_id = ?", campaignId)).isEqualTo(stock);
        });
    }

    @Test
    void lotteryTurnsAnEmptyPrizeIntoMissAndCountsDailyLimits() {
        Instant now = Instant.now();
        Map<String, Object> coupon = Map.of("type", "FIXED_AMOUNT", "faceValue", 10.00, "minSpend", 0,
                "validity", Map.of("type", "RELATIVE", "days", 3));
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", "lottery-" + UUID.randomUUID());
        request.put("playType", "LOTTERY");
        request.put("startAt", AdminApi.iso(now.minus(Duration.ofMinutes(1))));
        request.put("endAt", AdminApi.iso(now.plus(Duration.ofHours(1))));
        request.put("limits", Map.of("total", 5, "daily", 3));
        // always draws the prize; only 2 in stock
        request.put("prizes", List.of(Map.of("name", "always", "probabilityBp", 10000, "stockTotal", 2,
                "coupon", coupon)));
        long campaignId = api.publish(request);
        long user = newUser();

        List<String> results = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            // stay under the per-user rate limit (2 per second)
            nextSecond();
            Response response = api.participate(campaignId, user, key());
            assertThat(response.status()).as(response.toString()).isEqualTo(200);
            results.add(response.read("$.data.result"));
        }
        assertThat(results).containsExactly("WIN", "WIN", "MISS");
        nextSecond();
        Response fourth = api.participate(campaignId, user, key());
        assertThat(fourth.code()).isEqualTo(11009);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.queryForList(
                "SELECT CONCAT(seq, ':', result, ':', COALESCE(prize_id, 0) > 0) FROM participation "
                        + "WHERE campaign_id = ? ORDER BY seq", String.class, campaignId))
                .containsExactly("1:WIN:1", "2:WIN:1", "3:MISS:0"));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(count("SELECT COUNT(*) FROM user_coupon WHERE campaign_id = ?", campaignId)).isEqualTo(2));
    }

    @Test
    void requestValidationAndTransientRejectionsReleaseTheKey() {
        Instant now = Instant.now();
        Map<String, Object> request = new LinkedHashMap<>(couponClaim(5, 1));
        request.put("startAt", AdminApi.iso(now.plus(Duration.ofSeconds(3))));
        long campaignId = api.publish(request);
        long user = newUser();

        assertThat(api.participate(campaignId, user, null).code()).isEqualTo(11012);
        assertThat(api.participate(campaignId, user, "bad key!").code()).isEqualTo(90008);
        assertThat(rest.postForEntity("/api/v1/app/campaigns/" + campaignId + "/participations", null,
                String.class).getStatusCode().value()).as("no X-User-Id").isEqualTo(401);

        String key = key();
        Response early = api.participate(campaignId, user, key);
        assertThat(early.status()).isEqualTo(409);
        assertThat(early.code()).isEqualTo(11001);
        // not active is transient: the same key works once the campaign starts
        await().atMost(Duration.ofSeconds(10)).until(() -> Instant.now().isAfter(now.plusSeconds(3)));
        assertThat(api.participate(campaignId, user, key).<String>read("$.data.result")).isEqualTo("WIN");
    }

    @Test
    void finalRejectionsAreReplayedForTheSameKey() {
        long campaignId = api.publish(couponClaim(1, 1));
        assertThat(api.participate(campaignId, newUser(), key()).status()).isEqualTo(200);

        long late = newUser();
        String key = key();
        assertThat(api.participate(campaignId, late, key).code()).isEqualTo(11010);
        assertThat(api.participate(campaignId, late, key).code()).as("stored rejection").isEqualTo(11010);
    }

    @Test
    void rateLimitBlacklistAndMutexGroup() {
        // rate limit: 1 request per second
        assertThat(api.call(HttpMethod.PUT, "/api/v1/admin/campaign-settings/participation_user_qps", "admin-1",
                "ADMIN", Map.of("value", 1)).status()).isEqualTo(200);
        try {
            long campaignId = api.publish(couponClaim(50, 10));
            long user = newUser();
            List<Integer> codes = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                codes.add(api.participate(campaignId, user, key()).code());
            }
            assertThat(codes).contains(0, 11003);
        } finally {
            api.call(HttpMethod.PUT, "/api/v1/admin/campaign-settings/participation_user_qps", "admin-1", "ADMIN",
                    Map.of("value", 2));
        }

        // blacklist by user and by device
        long campaignId = api.publish(couponClaim(50, 10));
        long blocked = newUser();
        Response added = api.post("/api/v1/admin/blacklist", "admin-1", "ADMIN",
                Map.of("type", "USER", "value", Long.toString(blocked), "reason", "fraud"));
        assertThat(added.status()).as(added.toString()).isEqualTo(200);
        Response rejected = api.participate(campaignId, blocked, key());
        assertThat(rejected.status()).isEqualTo(403);
        assertThat(rejected.code()).isEqualTo(11002);
        api.post("/api/v1/admin/blacklist", "admin-1", "ADMIN",
                Map.of("type", "DEVICE", "value", "dev-bad", "reason", "emulator"));
        assertThat(api.app(HttpMethod.POST, "/api/v1/app/campaigns/" + campaignId + "/participations", newUser(),
                key(), "dev-bad").code()).isEqualTo(11002);
        api.call(HttpMethod.DELETE, "/api/v1/admin/blacklist/" + added.read("$.data.id"), "admin-1", "ADMIN", null);
        assertThat(api.participate(campaignId, blocked, key()).status()).isEqualTo(200);

        // mutex group: winning one campaign blocks the other (PRD CMP-206)
        String group = "g-" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> a = new LinkedHashMap<>(couponClaim(10, 1));
        a.put("mutexGroup", group);
        Map<String, Object> b = new LinkedHashMap<>(couponClaim(10, 1));
        b.put("mutexGroup", group);
        long campaignA = api.publish(a);
        long campaignB = api.publish(b);
        long user = newUser();
        assertThat(api.participate(campaignA, user, key()).status()).isEqualTo(200);
        assertThat(api.participate(campaignB, user, key()).code()).isEqualTo(11007);
        assertThat(api.participate(campaignB, newUser(), key()).status()).isEqualTo(200);
    }

    @Test
    void eligibilityIsCheckedThroughAudienceServiceAndFailsClosed() {
        Map<String, Object> request = new LinkedHashMap<>(couponClaim(10, 1));
        request.put("eligibility", Map.of("newCustomerOnly", true, "minMemberLevel", "GOLD"));
        long campaignId = api.publish(request);

        AudienceStub.failRule("NEW_CUSTOMER");
        Response notNew = api.participate(campaignId, newUser(), key());
        assertThat(notNew.status()).isEqualTo(403);
        assertThat(notNew.code()).isEqualTo(11005);

        AudienceStub.failRule("MEMBER_LEVEL");
        assertThat(api.participate(campaignId, newUser(), key()).code()).isEqualTo(11004);

        AudienceStub.unavailable();
        long user = newUser();
        String key = key();
        Response down = api.participate(campaignId, user, key);
        assertThat(down.status()).isEqualTo(503);
        assertThat(down.code()).isEqualTo(11014);

        // the Feign read timeout (300 ms) must cut a slow answer, before the 1 s circuit-breaker time limiter
        AudienceStub.eligibleAfter(700);
        Response slow = api.participate(campaignId, newUser(), key());
        assertThat(slow.code()).as("answer after 700 ms exceeds the 300 ms read timeout").isEqualTo(11014);

        AudienceStub.eligibleAll();
        assertThat(api.participate(campaignId, user, key).<String>read("$.data.result"))
                .as("the key was released, so the retry succeeds").isEqualTo("WIN");
    }
}
