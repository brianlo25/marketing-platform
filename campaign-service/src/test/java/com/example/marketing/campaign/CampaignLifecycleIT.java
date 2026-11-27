package com.example.marketing.campaign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.campaign.application.CampaignLifecycleJob;
import com.example.marketing.campaign.infrastructure.redis.RedisKeys;
import com.example.marketing.campaign.support.AdminApi;
import com.example.marketing.campaign.support.AdminApi.Response;
import com.example.marketing.campaign.support.IntegrationTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Scheduled lifecycle (PRD CMP-006, CMP-008): start, end, preheat rebuild, Redis status re-sync and the
 * cluster-wide job lock.
 */
class CampaignLifecycleIT extends IntegrationTestBase {

    private static final String BASE = "/api/v1/admin/campaigns";

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private CampaignLifecycleJob job;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JdbcTemplate jdbc;

    private AdminApi api;

    @BeforeEach
    void setUp() {
        api = new AdminApi(rest);
    }

    /**
     * Creates, submits and approves a campaign; returns its id.
     */
    private long publish(Instant startAt, Instant endAt) {
        String name = "life-" + UUID.randomUUID().toString().substring(0, 8);
        Response created = api.post(BASE, "op-1", "OPERATOR", AdminApi.couponClaim(name, startAt, endAt));
        String id = created.read("$.data.id");
        assertThat(api.post(BASE + "/" + id + "/submit", "op-1", "OPERATOR", null).status()).isEqualTo(200);
        Response approved = api.post(BASE + "/" + id + "/approve", "approver-1", "APPROVER", null);
        assertThat(approved.<String>read("$.data.preheatStatus")).as(approved.toString()).isEqualTo("DONE");
        return Long.parseLong(id);
    }

    private String status(long id) {
        return jdbc.queryForObject("SELECT status FROM campaign WHERE id = ?", String.class, id);
    }

    private String redisStatus(long id) {
        return redis.<String, String>opsForHash().get(RedisKeys.meta(id), "status");
    }

    private List<String> logActions(long id) {
        return jdbc.queryForList("SELECT CONCAT(action, ':', operator_type) FROM campaign_status_log "
                + "WHERE campaign_id = ? ORDER BY created_at, id", String.class, id);
    }

    private long prizeId(long campaignId) {
        return jdbc.queryForObject("SELECT id FROM campaign_prize WHERE campaign_id = ?", Long.class, campaignId);
    }

    @Test
    void startsWhenDueAndEndsAfterEndTime() {
        Instant now = Instant.now();
        Instant endAt = now.plusSeconds(4);
        long id = publish(now.minus(Duration.ofMinutes(1)), endAt);
        assertThat(status(id)).isEqualTo("PUBLISHED");

        assertThat(job.runOnce()).isTrue();
        assertThat(status(id)).isEqualTo("RUNNING");
        assertThat(redisStatus(id)).isEqualTo("RUNNING");

        await().atMost(Duration.ofSeconds(10)).until(() -> Instant.now().isAfter(endAt));
        job.runOnce();
        assertThat(status(id)).isEqualTo("ENDED");
        assertThat(redisStatus(id)).isEqualTo("ENDED");
        assertThat(logActions(id)).containsExactly("SUBMIT:ADMIN", "APPROVE:ADMIN", "START:SYSTEM", "END:SYSTEM");

        job.runOnce();
        assertThat(logActions(id)).as("terminal campaigns are not touched again").hasSize(4);
    }

    @Test
    void campaignsNotYetDueStayPublished() {
        Instant now = Instant.now();
        long id = publish(now.plus(Duration.ofHours(1)), now.plus(Duration.ofHours(2)));

        job.runOnce();

        assertThat(status(id)).isEqualTo("PUBLISHED");
    }

    @Test
    void lostPreheatIsRebuiltWithoutRestoringConsumedStock() {
        Instant now = Instant.now();
        long id = publish(now.plus(Duration.ofMinutes(5)), now.plus(Duration.ofHours(1)));
        String stockKey = RedisKeys.stock(id, prizeId(id));
        // participation consumed stock, then the meta key was lost (e.g. evicted)
        redis.opsForValue().set(stockKey, "7");
        redis.delete(RedisKeys.meta(id));

        job.runOnce();

        assertThat(redisStatus(id)).isEqualTo("PUBLISHED");
        assertThat(redis.opsForValue().get(stockKey)).isEqualTo("7");
        assertThat(redis.getExpire(stockKey, TimeUnit.SECONDS)).isPositive();
        assertThat(status(id)).isEqualTo("PUBLISHED");

        // everything gone (Redis restarted without persistence): rebuilt from the DB, then started in the same run
        jdbc.update("UPDATE campaign SET start_at = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minusSeconds(1)), id);
        redis.delete(List.of(RedisKeys.meta(id), stockKey, RedisKeys.budget(id)));
        job.runOnce();
        assertThat(redis.opsForValue().get(stockKey)).isEqualTo("100");
        assertThat(status(id)).isEqualTo("RUNNING");
    }

    @Test
    void redisStatusIsResyncedFromTheDatabase() {
        Instant now = Instant.now();
        long id = publish(now.plus(Duration.ofHours(1)), now.plus(Duration.ofHours(2)));
        assertThat(api.post(BASE + "/" + id + "/offline", "approver-1", "APPROVER", Map.of("reason", "stop"))
                .status()).isEqualTo(200);
        // simulate a lost status update after going offline
        redis.opsForHash().put(RedisKeys.meta(id), "status", "PUBLISHED");

        job.runOnce();

        assertThat(redisStatus(id)).isEqualTo("OFFLINE");
    }

    @Test
    void manualPreheatRequiresAdminAndPublishedCampaign() {
        Instant now = Instant.now();
        long id = publish(now.plus(Duration.ofHours(1)), now.plus(Duration.ofHours(2)));
        redis.delete(RedisKeys.meta(id));

        assertThat(api.post(BASE + "/" + id + "/preheat", "approver-1", "APPROVER", null).status()).isEqualTo(403);
        Response preheated = api.post(BASE + "/" + id + "/preheat", "admin-1", "ADMIN", null);
        assertThat(preheated.status()).isEqualTo(200);
        assertThat(redisStatus(id)).isEqualTo("PUBLISHED");

        Response draft = api.post(BASE, "op-1", "OPERATOR", Map.of("name", "life-draft", "playType", "LOTTERY"));
        Response notPublished = api.post(BASE + "/" + draft.read("$.data.id") + "/preheat", "admin-1", "ADMIN",
                null);
        assertThat(notPublished.code()).isEqualTo(10002);
    }

    @Test
    void concurrentJobRunsStartTheCampaignOnce() throws Exception {
        Instant now = Instant.now();
        long id = publish(now.minus(Duration.ofMinutes(1)), now.plus(Duration.ofHours(1)));
        int replicas = 4;
        ExecutorService executor = Executors.newFixedThreadPool(replicas);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> runs = new java.util.ArrayList<>();
            for (int i = 0; i < replicas; i++) {
                runs.add(executor.submit(() -> {
                    start.await();
                    return job.runOnce();
                }));
            }
            start.countDown();
            for (Future<Boolean> run : runs) {
                run.get(60, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(status(id)).isEqualTo("RUNNING");
        assertThat(logActions(id)).filteredOn(a -> a.startsWith("START")).hasSize(1);
    }
}
