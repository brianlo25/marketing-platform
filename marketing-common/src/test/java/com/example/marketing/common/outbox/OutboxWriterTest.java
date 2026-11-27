package com.example.marketing.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.example.marketing.common.json.MarketingJacksonModule;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class OutboxWriterTest {

    private static final Instant NOW = Instant.parse("2026-11-11T02:00:00.123456Z");

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .registerModule(new MarketingJacksonModule());
    private final OutboxMapper mapper = mock(OutboxMapper.class);
    private final OutboxRelay relay = mock(OutboxRelay.class);
    private final OutboxProperties properties = new OutboxProperties(true, Duration.ofSeconds(3),
            Duration.ofSeconds(1), 200, Duration.ofSeconds(30), 10, Duration.ofSeconds(60), Duration.ofSeconds(3),
            Duration.ofDays(3));
    private final OutboxWriter writer = new OutboxWriter(mapper, relay, () -> 1860000000000000001L, objectMapper,
            Clock.fixed(NOW, ZoneOffset.UTC), () -> Map.of("traceparent", "00-t-s-01"), "campaign-service",
            properties);

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void refusesToWriteOutsideTransaction() {
        assertThatThrownBy(() -> writer.append("MKT_T", "TAG", "k", "TYPE", Map.of()))
                .isInstanceOf(IllegalStateException.class);
        verify(mapper, never()).insert(any());
    }

    @Test
    void writesEnvelopeAndSendsAfterCommit() throws Exception {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        long id = writer.append("MKT_T", "TAG", "k-1", "THING_HAPPENED", Map.of("thingId", 42L));

        ArgumentCaptor<OutboxMessage> captor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(mapper).insert(captor.capture());
        OutboxMessage message = captor.getValue();
        assertThat(id).isEqualTo(1860000000000000001L);
        assertThat(message.getId()).isEqualTo(id);
        assertThat(message.getStatus()).isEqualTo(OutboxStatus.NEW);
        assertThat(message.getMsgKey()).isEqualTo("k-1");
        // stored with millisecond precision (DATETIME(3)); the scan may pick it up after the initial delay
        assertThat(message.getCreatedAt()).isEqualTo(Instant.parse("2026-11-11T02:00:00.123Z"));
        assertThat(message.getNextRetryAt()).isEqualTo(Instant.parse("2026-11-11T02:00:03.123Z"));

        OutboxPayload payload = objectMapper.readValue(message.getPayload(), OutboxPayload.class);
        assertThat(payload.headers()).containsEntry("traceparent", "00-t-s-01");
        JsonNode body = payload.body();
        assertThat(body.get("eventId").asText()).isEqualTo("1860000000000000001");
        assertThat(body.get("eventType").asText()).isEqualTo("THING_HAPPENED");
        assertThat(body.get("source").asText()).isEqualTo("campaign-service");
        assertThat(body.get("payload").get("thingId").asText()).isEqualTo("42");

        verify(relay, never()).sendAsync(anyLong(), any());
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(relay).sendAsync(id, message.getNextRetryAt());
    }
}
