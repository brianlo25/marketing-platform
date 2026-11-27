package com.example.marketing.campaign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.campaign.application.participation.CouponExpiringJob;
import com.example.marketing.campaign.support.AdminApi;
import com.example.marketing.campaign.support.AdminApi.Response;
import com.example.marketing.campaign.support.AudienceStub;
import com.example.marketing.campaign.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Coupon expiry notices, redemption by paid orders and campaign results (PRD CMP-308, CMP-309, CMP-310, 6.6, 6.7).
 */
class CouponRedemptionIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CouponExpiringJob expiringJob;
    @Autowired
    private RocketMQTemplate rocketMQTemplate;
    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void couponsAreNoticedOnceRedeemedOnceAndCounted() throws Exception {
        AudienceStub.eligibleAll();
        AdminApi api = new AdminApi(rest);
        Instant now = Instant.now();
        Map<String, Object> request = new LinkedHashMap<>(AdminApi.couponClaim("redeem-" + UUID.randomUUID(),
                now.minus(Duration.ofMinutes(1)), now.plus(Duration.ofHours(1))));
        request.put("eligibility", Map.of("newCustomerOnly", false));
        long campaignId = api.publish(request);
        List<Long> users = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            long user = ThreadLocalRandom.current().nextLong(1L << 40, 1L << 50);
            users.add(user);
            Response result = api.participate(campaignId, user, "k-" + UUID.randomUUID());
            assertThat(result.<String>read("$.data.result")).as(result.toString()).isEqualTo("WIN");
        }
        await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_coupon WHERE campaign_id = ?", Integer.class, campaignId) == 3);
        long first = coupon(users.get(0));
        long second = coupon(users.get(1));

        // CMP-308: one coupon ends within 24 hours → exactly one notice, also when the job runs again
        jdbc.update("UPDATE user_coupon SET valid_to = ? WHERE id = ?",
                Timestamp.from(now.plus(Duration.ofHours(2))), first);
        expiringJob.runOnce();
        expiringJob.runOnce();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_message WHERE topic = ? AND msg_key = ?",
                Integer.class, MqTopics.COUPON_EXPIRING, Long.toString(first))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_message WHERE topic = ? AND msg_key = ?",
                Integer.class, MqTopics.COUPON_EXPIRING, Long.toString(second))).isZero();

        // CMP-309: redemption by ORDER_PAID, idempotent per order
        long order = ThreadLocalRandom.current().nextLong(1L << 40, 1L << 50);
        orderPaid(order, users.get(0), "800.00", List.of(first));
        orderPaid(order, users.get(0), "800.00", List.of(first));
        await().atMost(Duration.ofSeconds(30)).until(() -> "USED".equals(status(first)));
        assertThat(jdbc.queryForObject("SELECT order_id FROM user_coupon WHERE id = ?", Long.class, first))
                .isEqualTo(order);
        assertThat(result(order)).isEqualTo("SUCCESS");

        orderPaid(order + 1, users.get(0), "800.00", List.of(first));
        orderPaid(order + 2, users.get(1), "300.00", List.of(second));
        orderPaid(order + 3, users.get(2), "800.00", List.of(second));
        await().atMost(Duration.ofSeconds(30)).until(() -> reason(order + 1) != null && reason(order + 2) != null
                && reason(order + 3) != null);
        assertThat(reason(order + 1)).as("already used").isEqualTo("COUPON_NOT_AVAILABLE");
        assertThat(reason(order + 2)).as("min spend 500").isEqualTo("MIN_SPEND_NOT_MET");
        assertThat(reason(order + 3)).isEqualTo("NOT_OWNER");
        assertThat(status(second)).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon_redemption WHERE order_id = ?", Integer.class,
                order)).as("one row per order").isEqualTo(1);

        // CMP-310
        Response stats = api.call(HttpMethod.GET, "/api/v1/admin/campaigns/" + campaignId + "/stats", "op-1",
                "OPERATOR", null);
        assertThat(stats.<String>read("$.data.participantCount")).isEqualTo("3");
        assertThat(stats.<String>read("$.data.issuedCount")).isEqualTo("3");
        assertThat(stats.<String>read("$.data.redeemedCount")).isEqualTo("1");
        assertThat(stats.<Double>read("$.data.redemptionRate")).isEqualTo(0.3333);
        assertThat(stats.<Integer>read("$.data.prizes[0].stockTotal")).isEqualTo(100);
        assertThat(stats.<String>read("$.data.prizes[0].remaining")).isEqualTo("97");
    }

    private long coupon(long userId) {
        return jdbc.queryForObject("SELECT id FROM user_coupon WHERE user_id = ?", Long.class, userId);
    }

    private String status(long couponId) {
        return jdbc.queryForObject("SELECT status FROM user_coupon WHERE id = ?", String.class, couponId);
    }

    private String result(long orderId) {
        List<String> rows = jdbc.queryForList("SELECT result FROM coupon_redemption WHERE order_id = ?", String.class,
                orderId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private String reason(long orderId) {
        List<String> rows = jdbc.queryForList("SELECT fail_reason FROM coupon_redemption WHERE order_id = ?",
                String.class, orderId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void orderPaid(long orderId, long userId, String amount, List<Long> couponIds) throws Exception {
        long eventId = ThreadLocalRandom.current().nextLong(1L << 50, 1L << 62);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", Long.toString(userId));
        payload.put("orderId", Long.toString(orderId));
        payload.put("amount", amount);
        payload.put("couponIds", couponIds.stream().map(String::valueOf).toList());
        payload.put("paidAt", Instant.now().toString());
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", Long.toString(eventId));
        envelope.put("eventType", "ORDER_PAID");
        envelope.put("occurredAt", Instant.now().toString());
        envelope.put("source", "test");
        envelope.put("schemaVersion", 1);
        envelope.put("payload", payload);
        rocketMQTemplate.getProducer().send(new Message(MqTopics.USER_EVENT, "ORDER_PAID", Long.toString(eventId),
                objectMapper.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8)));
    }
}
