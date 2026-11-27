package com.example.marketing.audience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.audience.domain.port.AudienceCaches;
import com.example.marketing.audience.support.Api;
import com.example.marketing.audience.support.Api.Response;
import com.example.marketing.audience.support.IntegrationTestBase;
import com.example.marketing.audience.support.TestUsers;
import com.example.marketing.audience.support.TestUsers.Profile;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Behaviour aggregation from {@code MKT_USER_EVENT} / {@code MKT_CAMPAIGN_PARTICIPATED} (PRD AUD-003) and dynamic
 * matching on it (AUD-008, 6.9.6), including the campaign eligibility audience step (CMP-203).
 */
class BehaviorMatchIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RocketMQTemplate rocketMQTemplate;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private AudienceCaches caches;

    private Api api;

    @BeforeEach
    void setUp() {
        api = new Api(rest);
    }

    private static long eventId() {
        return ThreadLocalRandom.current().nextLong(1L << 50, 1L << 62);
    }

    private void send(String topic, String type, long eventId, Instant occurredAt, Map<String, Object> payload)
            throws Exception {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", Long.toString(eventId));
        envelope.put("eventType", type);
        envelope.put("occurredAt", occurredAt.toString());
        envelope.put("source", "test");
        envelope.put("schemaVersion", 1);
        envelope.put("payload", payload);
        rocketMQTemplate.getProducer().send(new Message(topic, type, Long.toString(eventId),
                objectMapper.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8)));
    }

    private void userEvent(String type, long userId, Instant occurredAt, long eventId) throws Exception {
        send(MqTopics.USER_EVENT, type, eventId, occurredAt, Map.of("userId", Long.toString(userId)));
    }

    private Integer count(long userId, String type) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(event_count), 0) FROM user_behavior_daily "
                + "WHERE user_id = ? AND event_type = ?", Integer.class, userId, type);
    }

    private void profile(long userId, String level, String city) {
        TestUsers.insertProfiles(jdbc, List.of(new Profile(userId, level, city, null,
                Instant.now().minus(Duration.ofDays(200)), 0)));
    }

    @Test
    void eventsAreCountedOncePerEventIdEvenWhenRedelivered() throws Exception {
        long user = TestUsers.newRange();
        profile(user, "NORMAL", "台北市");
        long duplicated = eventId();
        userEvent("CART_ADD", user, Instant.now(), duplicated);
        userEvent("CART_ADD", user, Instant.now(), duplicated);
        userEvent("CART_ADD", user, Instant.now(), eventId());
        userEvent("LOGIN", user, Instant.now().minus(Duration.ofDays(3)), eventId());

        await().atMost(Duration.ofSeconds(60)).until(() -> count(user, "CART_ADD") == 2 && count(user, "LOGIN") == 1);
        Thread.sleep(2000);
        assertThat(count(user, "CART_ADD")).as("the redelivered event was skipped").isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT biz_date) FROM user_behavior_daily WHERE user_id = ?",
                Integer.class, user)).as("one row per business day").isEqualTo(2);
    }

    @Test
    void concurrentEventsOfOneUserAreAllCounted() throws Exception {
        long user = TestUsers.newRange();
        profile(user, "NORMAL", "台北市");
        int events = 300;
        List<Message> batch = new ArrayList<>();
        for (int i = 0; i < events; i++) {
            long id = eventId();
            Map<String, Object> envelope = Map.of("eventId", Long.toString(id), "eventType", "PAGE_VIEW",
                    "occurredAt", Instant.now().toString(), "source", "test", "schemaVersion", 1,
                    "payload", Map.of("userId", Long.toString(user), "page", "home"));
            batch.add(new Message(MqTopics.USER_EVENT, "PAGE_VIEW", Long.toString(id),
                    objectMapper.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8)));
            if (batch.size() == 100) {
                rocketMQTemplate.getProducer().send(batch);
                batch = new ArrayList<>();
            }
        }
        // the consumer runs these on many threads against the same (user, type, day) row
        await().atMost(Duration.ofSeconds(90)).until(() -> count(user, "PAGE_VIEW") >= events);
        Thread.sleep(1000);
        assertThat(count(user, "PAGE_VIEW")).isEqualTo(events);
    }

    @Test
    void paidOrdersCountAmountsAndEndTheNewCustomerStatus() throws Exception {
        long user = TestUsers.newRange();
        TestUsers.insertProfiles(jdbc, List.of(new Profile(user, "SILVER", "台北市", null,
                Instant.now().minus(Duration.ofDays(5)), 0)));
        Map<String, Object> request = Map.of("userId", Long.toString(user), "newCustomerOnly", true);
        assertThat(api.internal(HttpMethod.POST, "/internal/v1/eligibility/check", request)
                .<Boolean>read("$.data.eligible")).isTrue();

        send(MqTopics.USER_EVENT, "ORDER_PAID", eventId(), Instant.now(), Map.of("userId", Long.toString(user),
                "orderId", "1", "amount", "1250.50", "couponIds", List.of(), "paidAt", Instant.now().toString()));
        await().atMost(Duration.ofSeconds(60)).until(() -> jdbc.queryForObject(
                "SELECT total_order_count FROM user_profile WHERE user_id = ?", Integer.class, user) == 1);
        assertThat(jdbc.queryForObject("SELECT amount_sum FROM user_behavior_daily WHERE user_id = ? AND "
                + "event_type = 'ORDER_PAID'", String.class, user)).isEqualTo("1250.50");
        assertThat(api.internal(HttpMethod.POST, "/internal/v1/eligibility/check", request)
                .<String>read("$.data.failedRule")).as("the order evicted the cached profile").isEqualTo("NEW_CUSTOMER");
    }

    @Test
    void participationsCountAsBehaviour() throws Exception {
        long user = TestUsers.newRange();
        profile(user, "NORMAL", "台北市");
        long participationId = eventId();
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("participationId", Long.toString(participationId));
        event.put("campaignId", "1855000000000000001");
        event.put("userId", Long.toString(user));
        event.put("playType", "COUPON_CLAIM");
        event.put("participatedAt", Instant.now().toString());
        send(MqTopics.CAMPAIGN_PARTICIPATED, "COUPON_CLAIM", participationId, Instant.now(), event);
        await().atMost(Duration.ofSeconds(60)).until(() -> count(user, "CAMPAIGN_PARTICIPATED") == 1);
    }

    @Test
    void dynamicAudiencesMatchOnCurrentDataAndDriveEligibility() throws Exception {
        String city = "動態市-" + UUID.randomUUID().toString().substring(0, 6);
        long cartOnly = TestUsers.newRange();
        long cartAndPaid = cartOnly + 1;
        long nothing = cartOnly + 2;
        long otherCity = cartOnly + 3;
        for (long user : List.of(cartOnly, cartAndPaid, nothing)) {
            profile(user, "GOLD", city);
        }
        profile(otherCity, "GOLD", "其他");
        for (long user : List.of(cartOnly, cartAndPaid, otherCity)) {
            userEvent("CART_ADD", user, Instant.now().minus(Duration.ofDays(2)), eventId());
        }
        send(MqTopics.USER_EVENT, "ORDER_PAID", eventId(), Instant.now(), Map.of("userId",
                Long.toString(cartAndPaid), "amount", "10", "paidAt", Instant.now().toString()));
        await().atMost(Duration.ofSeconds(60)).until(() -> count(cartOnly, "CART_ADD") == 1
                && count(cartAndPaid, "CART_ADD") == 1 && count(otherCity, "CART_ADD") == 1
                && count(cartAndPaid, "ORDER_PAID") == 1);

        // PRD US-11: 金卡以上 AND 指定城市 AND 近 7 天有加購但沒有下單
        Map<String, Object> rule = Map.of("type", "AND", "children", List.of(
                Map.of("type", "ATTRIBUTE", "tag", "member_level", "operator", "GTE", "value", "GOLD"),
                Map.of("type", "ATTRIBUTE", "tag", "city", "operator", "EQ", "value", city),
                Map.of("type", "BEHAVIOR", "eventType", "CART_ADD", "windowDays", 7, "aggregation", "COUNT",
                        "operator", "GTE", "value", 1),
                Map.of("type", "BEHAVIOR", "eventType", "ORDER_PAID", "windowDays", 7, "aggregation", "COUNT",
                        "operator", "EQ", "value", 0)));
        Response created = api.operator(HttpMethod.POST, "/api/v1/admin/audiences",
                Map.of("name", "加購未結帳-" + city, "type", "DYNAMIC", "ruleTree", rule));
        String audienceId = created.id();
        long unknown = cartOnly + 99;
        List<String> users = List.of(cartOnly, cartAndPaid, nothing, otherCity, unknown).stream()
                .map(String::valueOf).toList();

        Response match = api.internal(HttpMethod.POST, "/internal/v1/audiences/match",
                Map.of("audienceId", audienceId, "userIds", users));
        assertThat(match.<List<String>>read("$.data.matchedUserIds")).containsExactly(Long.toString(cartOnly));

        // eligibility with the locked version (campaign side of CMP-203)
        Response lock = api.internal(HttpMethod.POST, "/internal/v1/audiences/" + audienceId + "/references",
                Map.of("refType", "CAMPAIGN", "refId", Long.toString(cartOnly)));
        int version = lock.read("$.data.versionNo");
        Map<String, Object> audience = new LinkedHashMap<>();
        audience.put("audienceId", audienceId);
        audience.put("versionNo", version);
        audience.put("snapshotId", null);
        assertThat(api.internal(HttpMethod.POST, "/internal/v1/eligibility/check",
                Map.of("userId", Long.toString(cartOnly), "audience", audience)).<Boolean>read("$.data.eligible"))
                .isTrue();
        Response rejected = api.internal(HttpMethod.POST, "/internal/v1/eligibility/check",
                Map.of("userId", Long.toString(cartAndPaid), "audience", audience));
        assertThat(rejected.<String>read("$.data.failedRule")).isEqualTo("AUDIENCE");
        assertThat(api.internal(HttpMethod.POST, "/internal/v1/eligibility/check",
                Map.of("userId", Long.toString(unknown), "audience", audience)).<String>read("$.data.failedRule"))
                .isEqualTo("USER_NOT_FOUND");

        // the immutable rule version is served from Redis without touching the DB
        assertThat(caches.version(Long.parseLong(audienceId), version, () -> {
            throw new AssertionError("rule should come from the cache");
        })).get().extracting(v -> v.ruleTree().type()).isEqualTo("AND");

        // results are cached for up to 60 seconds (PRD 6.9.6 rule 2)
        assertThat(redisKeyExists("mkt:audience:match:" + audienceId + ":v" + version + ":" + cartOnly)).isTrue();
        assertThat(api.internal(HttpMethod.POST, "/internal/v1/audiences/match",
                Map.of("audienceId", audienceId, "versionNo", 5, "userIds", users)).code()).isEqualTo(20013);
    }

    private boolean redisKeyExists(String key) {
        Long ttl = redis.getExpire(key);
        return Boolean.TRUE.equals(redis.hasKey(key)) && ttl != null && ttl > 0 && ttl <= 60;
    }
}
