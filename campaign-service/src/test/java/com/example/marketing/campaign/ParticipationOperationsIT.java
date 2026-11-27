package com.example.marketing.campaign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.campaign.application.CampaignLifecycleJob;
import com.example.marketing.campaign.infrastructure.redis.RedisKeys;
import com.example.marketing.campaign.support.AdminApi;
import com.example.marketing.campaign.support.AdminApi.Response;
import com.example.marketing.campaign.support.IntegrationTestBase;
import com.example.marketing.common.time.BusinessClock;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Reconciliation (PRD CMP-305), running-campaign adjustments (CMP-011, CMP-012) and the DLQ (ADR-0005).
 */
class ParticipationOperationsIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private CampaignLifecycleJob lifecycle;
    @Autowired
    private RocketMQTemplate rocketMQTemplate;

    private AdminApi api;

    @BeforeEach
    void setUp() {
        api = new AdminApi(rest);
    }

    private static long randomId() {
        return ThreadLocalRandom.current().nextLong(1L << 50, 1L << 60);
    }

    private long publish(int stock) {
        Instant now = Instant.now();
        Map<String, Object> request = new LinkedHashMap<>(AdminApi.couponClaim("ops-" + UUID.randomUUID(),
                now.minus(Duration.ofHours(1)), now.plus(Duration.ofHours(1))));
        request.put("eligibility", Map.of("newCustomerOnly", false));
        request.put("budgetAmount", null);
        @SuppressWarnings("unchecked")
        Map<String, Object> prize = new LinkedHashMap<>(((List<Map<String, Object>>) request.get("prizes")).get(0));
        prize.put("stockTotal", stock);
        request.put("prizes", List.of(prize));
        return api.publish(request);
    }

    private long prizeId(long campaignId) {
        return jdbc.queryForObject("SELECT id FROM campaign_prize WHERE campaign_id = ?", Long.class, campaignId);
    }

    private String stock(long campaignId) {
        return redis.opsForValue().get(RedisKeys.stock(campaignId, prizeId(campaignId)));
    }

    /**
     * Simulates a deduction made 5 minutes ago whose message never arrived (ADR-0002 extreme case).
     */
    private long craftDeduction(long campaignId, long userId, int seq, String idempotencyKey) {
        long participationId = randomId();
        Instant at = Instant.now().minus(Duration.ofMinutes(5));
        LocalDate day = BusinessClock.bizDate(at);
        String entry = userId + "|" + prizeId(campaignId) + "|" + seq + "|10000|" + day + "|" + at.toEpochMilli()
                + "|" + idempotencyKey + "|COUPON_CLAIM";
        redis.opsForHash().put(RedisKeys.journal(campaignId), Long.toString(participationId), entry);
        redis.opsForZSet().add(RedisKeys.journalIndex(campaignId), Long.toString(participationId), at.toEpochMilli());
        redis.opsForValue().decrement(RedisKeys.stock(campaignId, prizeId(campaignId)));
        redis.opsForHash().increment(RedisKeys.userTotal(campaignId), Long.toString(userId), 1);
        return participationId;
    }

    private Response reconcile(long campaignId) {
        Response report = api.post("/api/v1/admin/campaigns/" + campaignId + "/reconcile", "admin-1", "ADMIN", null);
        assertThat(report.status()).as(report.toString()).isEqualTo(200);
        return report;
    }

    @Test
    void reconcileWritesLostParticipationsAndGrantsTheCoupon() {
        long campaignId = publish(10);
        long user = randomId();
        long participationId = craftDeduction(campaignId, user, 1, "lost-" + UUID.randomUUID());

        Response report = reconcile(campaignId);

        assertThat(report.<Integer>read("$.data.journalChecked")).isEqualTo(1);
        assertThat(report.<Integer>read("$.data.journalRepaired")).isEqualTo(1);
        assertThat(report.<String>read("$.data.status")).isEqualTo("FIXED");
        assertThat(jdbc.queryForObject("SELECT source FROM participation WHERE id = ?", String.class,
                participationId)).isEqualTo("RECONCILE");
        assertThat(redis.opsForHash().hasKey(RedisKeys.journal(campaignId), Long.toString(participationId))).isFalse();
        assertThat(stock(campaignId)).as("the deduction stays").isEqualTo("9");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_coupon WHERE participation_id = ?", Integer.class, participationId))
                .isEqualTo(1));
        assertThat(jdbc.queryForObject("SELECT issued_count FROM campaign_prize WHERE campaign_id = ?",
                Integer.class, campaignId)).isEqualTo(1);

        Response consistent = reconcile(campaignId);
        assertThat(consistent.<String>read("$.data.status")).isEqualTo("CONSISTENT");
        assertThat(api.get("/api/v1/admin/reconcile-reports?campaignId=" + campaignId, "admin-1", "ADMIN")
                .<Integer>read("$.data.total")).isEqualTo(2);
    }

    @Test
    void conflictingDeductionIsRevertedAsUndersold() {
        long campaignId = publish(10);
        long user = randomId();
        String key = "dup-" + UUID.randomUUID();
        assertThat(api.participate(campaignId, user, key).status()).isEqualTo(200);
        await().atMost(Duration.ofSeconds(30)).until(() -> redis.opsForHash().size(RedisKeys.journal(campaignId)) == 0);
        // Redis lost the idempotency key: the same request was deducted twice
        craftDeduction(campaignId, user, 2, key);
        assertThat(stock(campaignId)).isEqualTo("8");

        Response report = reconcile(campaignId);

        assertThat(report.<Integer>read("$.data.journalReverted")).isEqualTo(1);
        assertThat(report.<String>read("$.data.status")).isEqualTo("UNDERSOLD");
        assertThat(stock(campaignId)).isEqualTo("9");
        assertThat(redis.opsForHash().get(RedisKeys.userTotal(campaignId), Long.toString(user))).isEqualTo("1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM participation WHERE campaign_id = ?", Integer.class,
                campaignId)).isEqualTo(1);
    }

    @Test
    void redisCountsAreCorrectedWithoutEverAddingStock() {
        long lostWrites = publish(10);
        assertThat(api.participate(lostWrites, randomId(), "a-" + UUID.randomUUID()).status()).isEqualTo(200);
        await().atMost(Duration.ofSeconds(30)).until(() -> redis.opsForHash().size(RedisKeys.journal(lostWrites)) == 0);
        // Redis forgot deductions (e.g. restored from an older snapshot): remaining 9 → 12
        redis.opsForValue().increment(RedisKeys.stock(lostWrites, prizeId(lostWrites)), 3);
        Response fixed = reconcile(lostWrites);
        assertThat(fixed.<String>read("$.data.status")).isEqualTo("FIXED");
        assertThat(fixed.<String>read("$.data.prizeDiffs[0].action")).isEqualTo("REDIS_DECREASED");
        assertThat(stock(lostWrites)).isEqualTo("9");

        long extraDeducted = publish(10);
        redis.opsForValue().decrement(RedisKeys.stock(extraDeducted, prizeId(extraDeducted)), 2);
        Response undersold = reconcile(extraDeducted);
        assertThat(undersold.<String>read("$.data.status")).isEqualTo("UNDERSOLD");
        assertThat(stock(extraDeducted)).as("never raised").isEqualTo("8");

        // DB has a participation the Redis user counter does not know about
        long userCounts = publish(10);
        long user = randomId();
        Timestamp old = Timestamp.from(Instant.now().minus(Duration.ofMinutes(10)));
        jdbc.update("INSERT INTO participation (id, campaign_id, user_id, seq, biz_date, idempotency_key, result, "
                        + "prize_id, cost, grant_status, source, participated_at, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 1, ?, ?, 'MISS', NULL, 0, 'NONE', 'NORMAL', ?, ?, ?)",
                randomId(), userCounts, user, java.sql.Date.valueOf(LocalDate.now()), "u-" + UUID.randomUUID(), old,
                old, old);
        Response users = reconcile(userCounts);
        assertThat(users.<Integer>read("$.data.userCountFixed")).isEqualTo(1);
        assertThat(redis.opsForHash().get(RedisKeys.userTotal(userCounts), Long.toString(user))).isEqualTo("1");
    }

    @Test
    void runningCampaignCanGetMoreStockAndALaterEnd() {
        long campaignId = publish(5);
        lifecycle.runOnce();
        Response detail = api.get("/api/v1/admin/campaigns/" + campaignId, "op-1", "OPERATOR");
        assertThat(detail.<String>read("$.data.status")).isEqualTo("RUNNING");
        int version = detail.read("$.data.version");
        long prizeId = prizeId(campaignId);

        Response noDecrease = api.post("/api/v1/admin/campaigns/" + campaignId + "/prizes/" + prizeId
                + "/stock-increase", "approver-1", "APPROVER", Map.of("delta", 0, "version", version));
        assertThat(noDecrease.code()).isEqualTo(90000);

        Response increased = api.post("/api/v1/admin/campaigns/" + campaignId + "/prizes/" + prizeId
                + "/stock-increase", "approver-1", "APPROVER", Map.of("delta", 10, "version", version));
        assertThat(increased.status()).as(increased.toString()).isEqualTo(200);
        assertThat(stock(campaignId)).isEqualTo("15");
        assertThat(jdbc.queryForObject("SELECT stock_total FROM campaign_prize WHERE id = ?", Integer.class, prizeId))
                .isEqualTo(15);

        Response stale = api.post("/api/v1/admin/campaigns/" + campaignId + "/prizes/" + prizeId + "/stock-increase",
                "approver-1", "APPROVER", Map.of("delta", 1, "version", version));
        assertThat(stale.code()).isEqualTo(90006);
        assertThat(stock(campaignId)).as("a rejected increase leaves Redis alone").isEqualTo("15");

        int newVersion = increased.read("$.data.version");
        Instant endAt = java.time.OffsetDateTime.parse(detail.<String>read("$.data.endAt")).toInstant();
        Response shorter = api.post("/api/v1/admin/campaigns/" + campaignId + "/extend", "approver-1", "APPROVER",
                Map.of("endAt", AdminApi.iso(endAt.minus(Duration.ofMinutes(1))), "version", newVersion));
        assertThat(shorter.code()).isEqualTo(10008);
        Instant later = endAt.plus(Duration.ofHours(2));
        Response extended = api.post("/api/v1/admin/campaigns/" + campaignId + "/extend", "approver-1", "APPROVER",
                Map.of("endAt", AdminApi.iso(later), "version", newVersion));
        assertThat(extended.status()).as(extended.toString()).isEqualTo(200);
        assertThat(redis.opsForHash().get(RedisKeys.meta(campaignId), "endAt"))
                .isEqualTo(Long.toString(later.toEpochMilli()));
    }

    @Test
    void failedRewardsGoToTheDlqAndCanBeResent() throws Exception {
        long campaignId = publish(5);
        long participationId = randomId();
        Timestamp now = Timestamp.from(Instant.now());
        // a MISS cannot be granted: the reward consumer rejects it as non-retryable
        jdbc.update("INSERT INTO participation (id, campaign_id, user_id, seq, biz_date, idempotency_key, result, "
                        + "prize_id, cost, grant_status, source, participated_at, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 1, ?, ?, 'MISS', NULL, 0, 'NONE', 'NORMAL', ?, ?, ?)",
                participationId, campaignId, randomId(), java.sql.Date.valueOf(LocalDate.now()),
                "d-" + UUID.randomUUID(), now, now, now);
        String body = "{\"eventId\":\"" + participationId + "\",\"eventType\":\"REWARD_GRANT\",\"schemaVersion\":1,"
                + "\"payload\":{\"participationId\":\"" + participationId + "\",\"campaignId\":\"" + campaignId
                + "\",\"userId\":\"1\",\"prizeId\":\"1\"}}";
        rocketMQTemplate.getProducer().send(new Message(MqTopics.REWARD_GRANT, "COUPON",
                Long.toString(participationId), body.getBytes(StandardCharsets.UTF_8)));

        await().atMost(Duration.ofSeconds(60)).until(() -> jdbc.queryForObject(
                "SELECT COUNT(*) FROM mq_dead_letter WHERE msg_key = ?", Integer.class,
                Long.toString(participationId)) == 1);
        Response list = api.get("/api/v1/admin/dlq/messages?consumerGroup=GID_CAMPAIGN_REWARD&status=NEW&size=100",
                "admin-1", "ADMIN");
        assertThat(list.status()).isEqualTo(200);
        String dlqId = jdbc.queryForObject("SELECT id FROM mq_dead_letter WHERE msg_key = ?", String.class,
                Long.toString(participationId));
        assertThat(list.<List<String>>read("$.data.items[*].id")).contains(dlqId);
        Response detail = api.get("/api/v1/admin/dlq/messages/" + dlqId, "admin-1", "ADMIN");
        assertThat(detail.<String>read("$.data.payload")).contains(Long.toString(participationId));
        assertThat(detail.<String>read("$.data.errorMessage")).contains("NonRetryableMessageException");

        assertThat(api.get("/api/v1/admin/dlq/messages", "op-1", "OPERATOR").status()).isEqualTo(403);
        Response resent = api.post("/api/v1/admin/dlq/messages/" + dlqId + "/resend", "admin-1", "ADMIN", null);
        assertThat(resent.<String>read("$.data.status")).isEqualTo("RESENT");
        assertThat(resent.<String>read("$.data.resentBy")).isEqualTo("admin-1");
        assertThat(api.post("/api/v1/admin/dlq/messages/" + dlqId + "/ignore", "admin-1", "ADMIN", null).code())
                .isEqualTo(90011);
        // the resent message fails again and lands in the DLQ a second time
        await().atMost(Duration.ofSeconds(60)).until(() -> jdbc.queryForObject(
                "SELECT COUNT(*) FROM mq_dead_letter WHERE msg_key = ?", Integer.class,
                Long.toString(participationId)) == 2);

        long outboxId = randomId();
        jdbc.update("INSERT INTO outbox_message (id, topic, tag, msg_key, payload, status, retry_count, "
                        + "next_retry_at, created_at) VALUES (?, ?, 'X', ?, '{\"headers\":{},\"body\":{}}', "
                        + "'FAILED', 10, ?, ?)", outboxId, MqTopics.REWARD_GRANT, "outbox-" + outboxId, now, now);
        assertThat(api.post("/api/v1/admin/dlq/outbox/" + outboxId + "/resend", "admin-1", "ADMIN", null).status())
                .isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT retry_count FROM outbox_message WHERE id = ?", Integer.class,
                outboxId)).isZero();
        assertThat(api.post("/api/v1/admin/dlq/outbox/" + outboxId + "/resend", "admin-1", "ADMIN", null).code())
                .isIn(90011);
        assertThat(api.post("/api/v1/admin/dlq/outbox/1/resend", "admin-1", "ADMIN", null).code()).isEqualTo(90010);
    }

    @Test
    void settingsAreValidated() {
        Response unknown = api.get("/api/v1/admin/campaign-settings/nope", "admin-1", "ADMIN");
        assertThat(unknown.code()).isEqualTo(13002);
        Response defaults = api.get("/api/v1/admin/campaign-settings/free_shipping_cost", "admin-1", "ADMIN");
        assertThat(defaults.<String>read("$.data.value")).isEqualTo("60.00");
        assertThat(api.call(HttpMethod.PUT, "/api/v1/admin/campaign-settings/free_shipping_cost", "admin-1", "ADMIN",
                Map.of("value", -1)).code()).isEqualTo(13002);
        Response saved = api.call(HttpMethod.PUT, "/api/v1/admin/campaign-settings/free_shipping_cost", "admin-1",
                "ADMIN", Map.of("value", 80.5));
        assertThat(saved.<String>read("$.data.value")).isEqualTo("80.5");
        api.call(HttpMethod.PUT, "/api/v1/admin/campaign-settings/free_shipping_cost", "admin-1", "ADMIN",
                Map.of("value", 60.00));
    }
}
