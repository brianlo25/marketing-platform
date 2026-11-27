package com.example.marketing.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class OutboxRelayTest {

    private static final Instant NOW = Instant.parse("2026-11-11T02:00:00Z");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final OutboxProperties properties = new OutboxProperties(true, Duration.ofSeconds(3),
            Duration.ofSeconds(1), 200, Duration.ofSeconds(30), 10, Duration.ofSeconds(60), Duration.ofSeconds(3),
            Duration.ofDays(3));
    private OutboxMapper mapper;
    private OutboxSender sender;
    private OutboxRelay relay;

    @BeforeEach
    void setUp() {
        mapper = mock(OutboxMapper.class);
        sender = mock(OutboxSender.class);
        relay = new OutboxRelay(mapper, sender, objectMapper, Clock.fixed(NOW, ZoneOffset.UTC), properties, null);
    }

    @Test
    void sendsClaimedRecordAndMarksItSent() throws Exception {
        OutboxMessage message = message(0);
        when(mapper.findDue(NOW, 200)).thenReturn(List.of(message));
        when(mapper.claim(1L, message.getNextRetryAt(), NOW.plusSeconds(30))).thenReturn(1);

        assertThat(relay.scanOnce()).isEqualTo(1);

        ArgumentCaptor<OutboxPayload> payload = ArgumentCaptor.forClass(OutboxPayload.class);
        verify(sender).send(eq(message), payload.capture());
        assertThat(payload.getValue().headers()).containsEntry("traceparent", "00-abc-def-01");
        assertThat(payload.getValue().body().get("eventId").asText()).isEqualTo("1");
        verify(mapper).markSent(1L, NOW);
    }

    @Test
    void skipsRecordClaimedByAnotherReplica() throws Exception {
        OutboxMessage message = message(0);
        when(mapper.findDue(NOW, 200)).thenReturn(List.of(message));
        when(mapper.claim(anyLong(), any(), any())).thenReturn(0);

        assertThat(relay.scanOnce()).isZero();

        verify(sender, never()).send(any(), any());
        verify(mapper, never()).markSent(anyLong(), any());
    }

    @Test
    void failedSendIsRetriedWithExponentialBackoff() throws Exception {
        OutboxMessage message = message(2);
        when(mapper.findDue(NOW, 200)).thenReturn(List.of(message));
        when(mapper.claim(anyLong(), any(), any())).thenReturn(1);
        doThrow(new IllegalStateException("broker down")).when(sender).send(any(), any());

        relay.scanOnce();

        // third failed attempt → wait 2^(3-1) = 4 seconds
        verify(mapper).markFailedAttempt(1L, 3, NOW.plusSeconds(4), OutboxStatus.NEW);
        verify(mapper, never()).markSent(anyLong(), any());
    }

    @Test
    void recordFailsAfterMaxRetries() throws Exception {
        OutboxMessage message = message(9);
        when(mapper.findDue(NOW, 200)).thenReturn(List.of(message));
        when(mapper.claim(anyLong(), any(), any())).thenReturn(1);
        doThrow(new IllegalStateException("broker down")).when(sender).send(any(), any());

        relay.scanOnce();

        verify(mapper).markFailedAttempt(eq(1L), eq(10), any(), eq(OutboxStatus.FAILED));
    }

    @Test
    void backoffIsCapped() {
        assertThat(relay.backoff(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(relay.backoff(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(relay.backoff(6)).isEqualTo(Duration.ofSeconds(32));
        assertThat(relay.backoff(7)).isEqualTo(Duration.ofSeconds(60));
        assertThat(relay.backoff(40)).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void sendAsyncIsIgnoredWhenStopped() {
        relay.sendAsync(1L, NOW);

        verify(mapper, never()).claim(anyLong(), any(), any());
    }

    @Test
    void purgeDeletesInBatchesUntilFewerRemain() {
        when(mapper.deleteSentBefore(any(), anyInt())).thenReturn(1000, 1000, 5);
        relay.start();
        try {
            assertThat(relay.purgeSent()).isEqualTo(2005);
        } finally {
            relay.stop();
        }
        verify(mapper, org.mockito.Mockito.times(3)).deleteSentBefore(NOW.minus(Duration.ofDays(3)), 1000);
    }

    private OutboxMessage message(int retryCount) throws Exception {
        OutboxMessage message = new OutboxMessage();
        message.setId(1L);
        message.setTopic("MKT_TEST");
        message.setTag("TAG");
        message.setMsgKey("key-1");
        message.setPayload(objectMapper.writeValueAsString(new OutboxPayload(Map.of("traceparent", "00-abc-def-01"),
                objectMapper.readTree("{\"eventId\":\"1\",\"payload\":{}}"))));
        message.setStatus(OutboxStatus.NEW);
        message.setRetryCount(retryCount);
        message.setNextRetryAt(NOW.minusSeconds(1));
        message.setCreatedAt(NOW.minusSeconds(10));
        return message;
    }
}
