package com.example.marketing.mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.marketing.mock.support.IntegrationTestBase;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Simulated channel providers and contacts (PRD RCH-007; docs/design/03-api.md section 5).
 */
class MockChannelIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void providersAcceptOnceRejectInvalidThrottleAndReportDelivery() {
        config("SMS", Map.of("latencyMs", 0, "failureRate", 0, "deliveryFailureRate", 0, "qpsLimit", 50,
                "receiptMaxDelayMs", 0));
        long messageId = ThreadLocalRandom.current().nextLong(1L << 40, 1L << 50);
        ResponseEntity<String> first = send("SMS", messageId, "0912345678", "您好");
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        String providerId = JsonPath.read(first.getBody(), "$.data.providerMsgId");
        ResponseEntity<String> again = send("SMS", messageId, "0912345678", "您好");
        assertThat(JsonPath.<String>read(again.getBody(), "$.data.providerMsgId")).as("idempotent by messageId")
                .isEqualTo(providerId);
        assertThat(send("SMS", messageId + 1, "12345", "x").getStatusCode().value()).isEqualTo(400);
        assertThat(send("SMS", messageId + 2, "0912345678", "x".repeat(71)).getStatusCode().value()).isEqualTo(400);
        assertThat(send("FAX", messageId + 3, "0912345678", "x").getStatusCode().value()).isEqualTo(400);

        // the receipt is sent and recorded right away with receiptMaxDelayMs = 0
        await().atMost(Duration.ofSeconds(20)).until(() -> "DELIVERED".equals(jdbc.queryForObject(
                "SELECT delivery_result FROM mock_channel_record WHERE channel = 'SMS' AND message_id = ?",
                String.class, messageId)));
        ResponseEntity<String> records = rest.getForEntity("/mock/v1/channels/SMS/records?messageId=" + messageId,
                String.class);
        assertThat(JsonPath.<List<?>>read(records.getBody(), "$.data")).hasSize(1);
        assertThat(JsonPath.<String>read(records.getBody(), "$.data[0].recipient")).isEqualTo("0912***678");

        config("EMAIL", Map.of("latencyMs", 0, "failureRate", 0, "deliveryFailureRate", 0, "qpsLimit", 3,
                "receiptMaxDelayMs", 5000));
        int throttled = 0;
        for (int i = 0; i < 20; i++) {
            if (send("EMAIL", messageId + 100 + i, "a@example.com", "c").getStatusCode().value() == 429) {
                throttled++;
            }
        }
        assertThat(throttled).as("over 3 per second").isPositive();

        config("APP_PUSH", Map.of("latencyMs", 0, "failureRate", 1, "deliveryFailureRate", 0, "qpsLimit", 500,
                "receiptMaxDelayMs", 0));
        assertThat(send("APP_PUSH", messageId + 500, "token-1", "c").getStatusCode().value()).isEqualTo(503);
        config("APP_PUSH", Map.of("latencyMs", 20, "failureRate", 0, "deliveryFailureRate", 0.02, "qpsLimit", 500,
                "receiptMaxDelayMs", 5000));
    }

    @Test
    void contactsAreReturnedForKnownUsers() {
        ResponseEntity<String> generated = rest.postForEntity("/mock/v1/users/generate", Map.of("count", 3),
                String.class);
        assertThat(generated.getStatusCode().value()).isEqualTo(200);
        List<String> ids = JsonPath.read(generated.getBody(), "$.data.sampleUserIds");
        ResponseEntity<String> contacts = post("/internal/v1/users/contacts",
                Map.of("userIds", List.of(ids.get(0), ids.get(1), "1")));
        assertThat(JsonPath.<List<?>>read(contacts.getBody(), "$.data")).hasSize(2);
        assertThat(JsonPath.<String>read(contacts.getBody(), "$.data[0].pushToken")).isNotBlank();
        assertThat(post("/internal/v1/users/contacts", Map.of("userIds", List.of())).getStatusCode().value())
                .isEqualTo(400);
    }

    private void config(String channel, Map<String, Object> config) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = rest.exchange("/mock/v1/channels/" + channel + "/config", HttpMethod.PUT,
                new HttpEntity<>(config, headers), String.class);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
    }

    private ResponseEntity<String> send(String channel, long messageId, String recipient, String content) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messageId", Long.toString(messageId));
        body.put("recipient", recipient);
        body.put("content", content);
        return post("/internal/v1/channels/" + channel + "/send", body);
    }

    private ResponseEntity<String> post(String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }
}
