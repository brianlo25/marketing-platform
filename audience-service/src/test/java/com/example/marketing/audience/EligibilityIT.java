package com.example.marketing.audience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.audience.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Profile copy from {@code MKT_USER_EVENT} and the eligibility endpoint campaign-service calls
 * (PRD 6.3, AUD-002 event part).
 */
class EligibilityIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RocketMQTemplate rocketMQTemplate;
    @Autowired
    private ObjectMapper objectMapper;

    private static long newUserId() {
        return ThreadLocalRandom.current().nextLong(1L << 50, 1L << 60);
    }

    private void sendUserEvent(String type, Map<String, Object> payload) throws Exception {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", Long.toString(newUserId()));
        envelope.put("eventType", type);
        envelope.put("occurredAt", Instant.now().toString());
        envelope.put("source", "mock-service");
        envelope.put("schemaVersion", 1);
        envelope.put("payload", payload);
        rocketMQTemplate.getProducer().send(new Message(MqTopics.USER_EVENT, type, envelope.get("eventId").toString(),
                objectMapper.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8)));
    }

    private Map<String, Object> registered(long userId, String level, Duration ago, Instant updatedAt) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", Long.toString(userId));
        payload.put("registerAt", Instant.now().minus(ago).toString());
        payload.put("memberLevel", level);
        payload.put("gender", "F");
        payload.put("city", "台北市");
        payload.put("updatedAt", updatedAt.toString());
        return payload;
    }

    private JsonNode check(long userId, String minLevel, boolean newCustomerOnly) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("userId", Long.toString(userId));
        request.put("minMemberLevel", minLevel);
        request.put("newCustomerOnly", newCustomerOnly);
        return objectMapper.readTree(rest.postForEntity("/internal/v1/eligibility/check", request, String.class)
                .getBody());
    }

    private void awaitProfile(long userId, String level) {
        await().atMost(Duration.ofSeconds(60)).until(() -> level.equals(jdbc.query(
                "SELECT member_level FROM user_profile WHERE user_id = ?",
                rs -> rs.next() ? rs.getString(1) : null, userId)));
    }

    @Test
    void registeredUserIsCheckedAgainstThresholds() throws Exception {
        long newGold = newUserId();
        sendUserEvent("USER_REGISTERED", registered(newGold, "GOLD", Duration.ofDays(2), Instant.now()));
        awaitProfile(newGold, "GOLD");

        assertThat(check(newGold, "GOLD", true).path("data").path("eligible").asBoolean()).isTrue();
        assertThat(check(newGold, "PLATINUM", false).path("data").path("failedRule").asText())
                .isEqualTo("MEMBER_LEVEL");

        long oldNormal = newUserId();
        sendUserEvent("USER_REGISTERED", registered(oldNormal, "NORMAL", Duration.ofDays(90), Instant.now()));
        awaitProfile(oldNormal, "NORMAL");
        assertThat(check(oldNormal, null, true).path("data").path("failedRule").asText()).isEqualTo("NEW_CUSTOMER");

        assertThat(check(newUserId(), null, true).path("data").path("failedRule").asText())
                .isEqualTo("USER_NOT_FOUND");

        Map<String, Object> withAudience = new LinkedHashMap<>();
        withAudience.put("userId", Long.toString(newGold));
        withAudience.put("audience", Map.of("audienceId", "1", "versionNo", 1));
        JsonNode audience = objectMapper.readTree(rest.postForEntity("/internal/v1/eligibility/check", withAudience,
                String.class).getBody());
        assertThat(audience.path("code").asInt()).as("audience matching arrives in M3").isEqualTo(90007);
    }

    @Test
    void profileUpdatesApplyInEventTimeOrder() throws Exception {
        long user = newUserId();
        Instant registeredAt = Instant.now().minusSeconds(60);
        sendUserEvent("USER_REGISTERED", registered(user, "NORMAL", Duration.ofDays(10), registeredAt));
        awaitProfile(user, "NORMAL");
        // cache the basic profile, so the update must also evict it
        assertThat(check(user, "SILVER", false).path("data").path("failedRule").asText()).isEqualTo("MEMBER_LEVEL");

        Instant newer = Instant.now();
        sendUserEvent("USER_PROFILE_UPDATED", Map.of("userId", Long.toString(user), "memberLevel", "GOLD",
                "updatedAt", newer.toString()));
        awaitProfile(user, "GOLD");
        assertThat(check(user, "SILVER", false).path("data").path("eligible").asBoolean()).isTrue();

        // a late, older event must not roll the level back
        sendUserEvent("USER_PROFILE_UPDATED", Map.of("userId", Long.toString(user), "memberLevel", "SILVER",
                "updatedAt", newer.minusSeconds(30).toString()));
        sendUserEvent("USER_REGISTERED", registered(user, "NORMAL", Duration.ofDays(10), registeredAt));
        Thread.sleep(3000);
        assertThat(jdbc.queryForObject("SELECT member_level FROM user_profile WHERE user_id = ?", String.class, user))
                .isEqualTo("GOLD");
    }
}
