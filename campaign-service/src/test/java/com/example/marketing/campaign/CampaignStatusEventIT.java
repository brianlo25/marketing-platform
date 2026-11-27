package com.example.marketing.campaign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.campaign.support.AdminApi;
import com.example.marketing.campaign.support.AdminApi.Response;
import com.example.marketing.campaign.support.IntegrationTestBase;
import com.example.marketing.common.outbox.OutboxRelay;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code MKT_CAMPAIGN_STATUS_CHANGED} through the outbox to a real RocketMQ broker (ADR-0001, PRD CMP-010).
 */
class CampaignStatusEventIT extends IntegrationTestBase {

    private static final List<MessageExt> RECEIVED = new CopyOnWriteArrayList<>();
    private static DefaultMQPushConsumer consumer;

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private OutboxRelay relay;
    @Autowired
    private ObjectMapper objectMapper;

    private AdminApi api;

    @BeforeAll
    static void subscribe() throws Exception {
        consumer = new DefaultMQPushConsumer("GID_TEST_STATUS_" + UUID.randomUUID().toString().substring(0, 8));
        consumer.setNamesrvAddr(ROCKETMQ.getNameServer());
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.subscribe(MqTopics.CAMPAIGN_STATUS_CHANGED, "*");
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

    @BeforeEach
    void setUp() {
        api = new AdminApi(rest);
    }

    private MessageExt awaitMessage(String key) {
        await().atMost(Duration.ofSeconds(60)).until(() -> RECEIVED.stream().anyMatch(m -> key.equals(m.getKeys())));
        return RECEIVED.stream().filter(m -> key.equals(m.getKeys())).findFirst().orElseThrow();
    }

    @Test
    void approvalIsPublishedAfterCommit() throws Exception {
        Instant now = Instant.now();
        String name = "event-" + UUID.randomUUID().toString().substring(0, 8);
        String id = api.post("/api/v1/admin/campaigns", "op-1", "OPERATOR",
                AdminApi.couponClaim(name, now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(2))))
                .read("$.data.id");
        api.post("/api/v1/admin/campaigns/" + id + "/submit", "op-1", "OPERATOR", null);
        Response approved = api.post("/api/v1/admin/campaigns/" + id + "/approve", "approver-1", "APPROVER", null);
        assertThat(approved.status()).isEqualTo(200);

        MessageExt message = awaitMessage(id + ":PUBLISHED");
        assertThat(message.getTags()).isEqualTo("PUBLISHED");
        JsonNode envelope = objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
        assertThat(envelope.get("eventType").asText()).isEqualTo("CAMPAIGN_STATUS_CHANGED");
        assertThat(envelope.get("source").asText()).isEqualTo("campaign-service");
        assertThat(envelope.get("schemaVersion").asInt()).isEqualTo(1);
        JsonNode payload = envelope.get("payload");
        assertThat(payload.get("campaignId").asText()).isEqualTo(id);
        assertThat(payload.get("fromStatus").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(payload.get("toStatus").asText()).isEqualTo("PUBLISHED");
        assertThat(payload.get("action").asText()).isEqualTo("APPROVE");
        assertThat(message.getUserProperty("traceparent")).as("trace context travels with the event")
                .startsWith("00-");

        String eventId = envelope.get("eventId").asText();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT status FROM outbox_message WHERE id = ?", String.class, Long.parseLong(eventId)))
                .isEqualTo("SENT"));
        // submit was published as well
        awaitMessage(id + ":PENDING_REVIEW");
    }

    @Test
    void theCallersTraceContinuesIntoTheResponseAndTheEvent() {
        // PRD PLT-008: one trace id from the incoming request (gateway) to the event the consumers receive
        String traceId = UUID.randomUUID().toString().replace("-", "");
        String traceparent = "00-" + traceId + "-" + traceId.substring(0, 16) + "-01";
        Instant now = Instant.now();
        String id = api.post("/api/v1/admin/campaigns", "op-1", "OPERATOR", AdminApi.couponClaim(
                "trace-" + traceId.substring(0, 8), now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(2))))
                .read("$.data.id");
        Response submitted = api.call(org.springframework.http.HttpMethod.POST,
                "/api/v1/admin/campaigns/" + id + "/submit", "op-1", "OPERATOR", null,
                java.util.Map.of("traceparent", traceparent));
        assertThat(submitted.status()).isEqualTo(200);
        assertThat(submitted.<String>read("$.traceId")).as("ApiResponse.traceId").isEqualTo(traceId);

        MessageExt message = awaitMessage(id + ":PENDING_REVIEW");
        assertThat(message.getUserProperty("traceparent")).as("the event carries the same trace")
                .startsWith("00-" + traceId + "-");
    }

    @Test
    void scanSendsRecordsMissedByTheImmediatePath() {
        long outboxId = 1_700_000_000_000_000_001L + (System.nanoTime() % 1_000_000);
        String key = "scan-" + outboxId;
        String payload = "{\"headers\":{},\"body\":{\"eventId\":\"" + outboxId + "\",\"eventType\":\"TEST\","
                + "\"payload\":{}}}";
        Timestamp past = Timestamp.from(Instant.now().minusSeconds(5));
        jdbc.update("INSERT INTO outbox_message (id, topic, tag, msg_key, payload, status, retry_count, "
                        + "next_retry_at, created_at) VALUES (?, ?, 'TEST', ?, ?, 'NEW', 0, ?, ?)",
                outboxId, MqTopics.CAMPAIGN_STATUS_CHANGED, key, payload, past, past);

        // the relay's own background scan may win the claim; either way the record is sent exactly by one of them
        relay.scanOnce();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT status FROM outbox_message WHERE id = ?", String.class, outboxId)).isEqualTo("SENT"));
        assertThat(awaitMessage(key).getTags()).isEqualTo("TEST");
    }
}
