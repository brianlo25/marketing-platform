package com.example.marketing.mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.mock.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Simulated members and their {@code MKT_USER_EVENT} messages (PRD PLT-011).
 */
class MockUserIT extends IntegrationTestBase {

    private static final List<MessageExt> RECEIVED = new CopyOnWriteArrayList<>();
    private static DefaultMQPushConsumer consumer;

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper objectMapper;

    @BeforeAll
    static void subscribe() throws Exception {
        consumer = new DefaultMQPushConsumer("GID_TEST_USERS_" + UUID.randomUUID().toString().substring(0, 8));
        consumer.setNamesrvAddr(ROCKETMQ.getNameServer());
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.subscribe(MqTopics.USER_EVENT, "*");
        consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            RECEIVED.addAll(messages);
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();
    }

    @AfterAll
    static void unsubscribe() {
        consumer.shutdown();
    }

    private JsonNode post(String path, Object body) throws IOException {
        return objectMapper.readTree(rest.postForEntity(path, body, String.class).getBody());
    }

    private JsonNode payload(MessageExt message) {
        try {
            return objectMapper.readTree(message.getBody()).get("payload");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private JsonNode awaitEvent(String tag, String userId) {
        await().atMost(Duration.ofSeconds(60)).until(() -> RECEIVED.stream()
                .filter(m -> tag.equals(m.getTags()))
                .anyMatch(m -> userId.equals(payload(m).path("userId").asText())));
        return RECEIVED.stream().filter(m -> tag.equals(m.getTags())).map(this::payload)
                .filter(p -> userId.equals(p.path("userId").asText())).findFirst().orElseThrow();
    }

    @Test
    void generatedUsersAreStoredAndAnnounced() throws IOException {
        JsonNode response = post("/mock/v1/users/generate", Map.of("count", 120, "seed", 7,
                "memberLevel", "GOLD", "registeredDaysAgo", 3));
        assertThat(response.path("code").asInt()).isZero();
        assertThat(response.path("data").path("generated").asInt()).isEqualTo(120);
        String userId = response.path("data").path("sampleUserIds").get(0).asText();
        assertThat(jdbc.queryForObject("SELECT member_level FROM mock_user WHERE id = ?", String.class,
                Long.parseLong(userId))).isEqualTo("GOLD");

        JsonNode registered = awaitEvent("USER_REGISTERED", userId);
        assertThat(registered.path("memberLevel").asText()).isEqualTo("GOLD");
        Instant registerAt = OffsetDateTime.parse(registered.path("registerAt").asText()).toInstant();
        assertThat(Duration.between(registerAt, Instant.now()).toDays()).isEqualTo(3);
        assertThat(registered.has("phone")).as("no contact details in events").isFalse();

        JsonNode user = objectMapper.readTree(rest.getForObject("/mock/v1/users/" + userId, String.class));
        assertThat(user.path("data").path("phone").asText()).contains("***");
    }

    @Test
    void profileChangesAreAnnouncedWithOnlyTheChangedFields() throws IOException {
        String userId = post("/mock/v1/users/generate", Map.of("count", 1, "memberLevel", "NORMAL"))
                .path("data").path("sampleUserIds").get(0).asText();

        String body = rest.exchange("/mock/v1/users/" + userId, HttpMethod.PATCH,
                new HttpEntity<>(Map.of("memberLevel", "PLATINUM")), String.class).getBody();
        assertThat(objectMapper.readTree(body).path("data").path("memberLevel").asText()).isEqualTo("PLATINUM");

        JsonNode changed = awaitEvent("USER_PROFILE_UPDATED", userId);
        assertThat(changed.path("memberLevel").asText()).isEqualTo("PLATINUM");
        assertThat(changed.path("city").isNull()).isTrue();
    }

    @Test
    void userListPagesInIdOrderWithoutContactDetails() throws IOException {
        post("/mock/v1/users/generate", Map.of("count", 30, "seed", 11));
        JsonNode first = objectMapper.readTree(rest.getForObject("/internal/v1/users?size=10", String.class));
        JsonNode items = first.path("data").path("items");
        assertThat(items).hasSize(10);
        long previous = 0;
        for (JsonNode item : items) {
            long id = Long.parseLong(item.path("userId").asText());
            assertThat(id).isGreaterThan(previous);
            previous = id;
            assertThat(item.has("phone") || item.has("email")).isFalse();
            assertThat(item.path("updatedAt").asText()).isNotBlank();
        }
        String cursor = first.path("data").path("nextCursor").asText();
        assertThat(cursor).isEqualTo(Long.toString(previous));
        JsonNode second = objectMapper.readTree(rest.getForObject("/internal/v1/users?size=10&cursor=" + cursor,
                String.class));
        assertThat(Long.parseLong(second.path("data").path("items").get(0).path("userId").asText()))
                .isGreaterThan(previous);
    }

    @Test
    void behaviourEventsCanBeBackdated() throws IOException {
        String userId = Long.toString(9_000_000_000L + System.nanoTime() % 1_000_000);
        Instant threeDaysAgo = Instant.now().minus(Duration.ofDays(3));
        JsonNode single = post("/mock/v1/events", Map.of("userId", userId, "type", "CART_ADD",
                "attributes", Map.of("skuId", "SKU-1", "quantity", 2), "occurredAt", threeDaysAgo.toString()));
        assertThat(single.path("data").path("sent").asInt()).isEqualTo(1);
        JsonNode cart = awaitEvent("CART_ADD", userId);
        assertThat(cart.path("skuId").asText()).isEqualTo("SKU-1");
        assertThat(cart.path("quantity").asInt()).isEqualTo(2);
        MessageExt message = RECEIVED.stream().filter(m -> "CART_ADD".equals(m.getTags()))
                .filter(m -> userId.equals(payload(m).path("userId").asText())).findFirst().orElseThrow();
        Instant occurredAt = OffsetDateTime.parse(objectMapper.readTree(message.getBody()).path("occurredAt").asText())
                .toInstant();
        assertThat(Duration.between(occurredAt, threeDaysAgo).abs()).isLessThan(Duration.ofSeconds(1));

        JsonNode batch = post("/mock/v1/events/batch", Map.of("events", List.of(
                Map.of("userId", userId, "type", "LOGIN"),
                Map.of("userId", userId, "type", "PAGE_VIEW", "attributes", Map.of("page", "home")))));
        assertThat(batch.path("data").path("sent").asInt()).isEqualTo(2);
        awaitEvent("LOGIN", userId);
        assertThat(awaitEvent("PAGE_VIEW", userId).path("page").asText()).isEqualTo("home");

        JsonNode invalid = post("/mock/v1/events", Map.of("userId", userId, "type", "ORDER_PAID"));
        assertThat(invalid.path("code").asInt()).as("orders have their own API (M5)").isEqualTo(90000);
    }

    @Test
    void paidOrdersAreStoredAndAnnouncedWithTheirCoupons() throws IOException {
        JsonNode generated = post("/mock/v1/users/generate", Map.of("count", 1, "seed", 11));
        String userId = generated.path("data").path("sampleUserIds").get(0).asText();
        JsonNode order = post("/mock/v1/orders", Map.of("userId", userId, "amount", "1299.50",
                "couponIds", List.of("101", "102")));
        assertThat(order.path("code").asInt()).as(order.toString()).isZero();
        String orderId = order.path("data").path("orderId").asText();
        assertThat(jdbc.queryForObject("SELECT amount FROM mock_order WHERE id = ?", java.math.BigDecimal.class,
                Long.parseLong(orderId))).isEqualByComparingTo("1299.50");

        JsonNode paid = awaitEvent("ORDER_PAID", userId);
        assertThat(paid.path("orderId").asText()).isEqualTo(orderId);
        assertThat(paid.path("amount").decimalValue()).isEqualByComparingTo("1299.50");
        assertThat(paid.path("couponIds").size()).isEqualTo(2);
        assertThat(paid.path("paidAt").isMissingNode()).isFalse();

        assertThat(post("/mock/v1/orders", Map.of("userId", "1", "amount", "10")).path("code").asInt())
                .as("unknown user").isEqualTo(90003);
        assertThat(post("/mock/v1/orders", Map.of("userId", userId, "amount", "-1")).path("code").asInt())
                .as("negative amount").isEqualTo(90000);
    }
}
