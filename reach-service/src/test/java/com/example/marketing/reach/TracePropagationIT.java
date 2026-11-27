package com.example.marketing.reach;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.support.IntegrationTestBase;
import com.example.marketing.reach.support.RemoteStub;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * PRD PLT-008: a consumer continues the trace of the message it handles, so the events it writes in turn carry the
 * same trace id (MQ → consumer → outbox → MQ).
 */
class TracePropagationIT extends IntegrationTestBase {

    @Autowired
    private MessageRepository messages;
    @Autowired
    private RocketMQTemplate rocketMQTemplate;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aReceiptKeepsTheTraceOfItsMessage() throws Exception {
        long id = RemoteStub.newId();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        messages.insertIgnore(List.of(ReachMessage.builder().id(id).taskId(id).executionId(id).dedupKey("T:" + id)
                .userId(id).channel(Channel.APP_PUSH).status(MessageStatus.SENT).planSendAt(now)
                .expireAt(now.plusSeconds(3600)).sentAt(now).createdAt(now).updatedAt(now).build()));

        String traceId = UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("messageId", Long.toString(id));
        payload.put("type", "DELIVERED");
        payload.put("occurredAt", now.toString());
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", Long.toString(RemoteStub.newId()));
        envelope.put("eventType", "DELIVERED");
        envelope.put("occurredAt", now.toString());
        envelope.put("source", "test");
        envelope.put("schemaVersion", 1);
        envelope.put("payload", payload);
        Message message = new Message(MqTopics.REACH_RECEIPT, "DELIVERED", id + ":DELIVERED",
                objectMapper.writeValueAsBytes(envelope));
        message.putUserProperty("traceparent", "00-" + traceId + "-" + traceId.substring(16) + "-01");
        rocketMQTemplate.getProducer().send(message);

        await().atMost(Duration.ofSeconds(60)).until(() -> messages.findById(id)
                .map(m -> m.getStatus() == MessageStatus.DELIVERED).orElse(false));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.queryForList(
                "SELECT payload FROM outbox_message WHERE topic = ? AND payload LIKE ?", String.class,
                MqTopics.REACH_RECORD_CHANGED, "%" + id + "%"))
                .as("the read-model event written by the receipt consumer")
                .anySatisfy(row -> assertThat(objectMapper.readTree(row.getBytes(StandardCharsets.UTF_8))
                        .path("headers").path("traceparent").asText()).startsWith("00-" + traceId + "-")));
    }
}
