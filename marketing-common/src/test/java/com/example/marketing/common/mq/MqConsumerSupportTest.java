package com.example.marketing.common.mq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.example.marketing.common.json.MarketingJacksonModule;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Retry versus DLQ decisions of the consumer base (ADR-0005).
 */
class MqConsumerSupportTest {

    private final DeadLetterMapper deadLetters = mock(DeadLetterMapper.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    @SuppressWarnings("unchecked")
    private final MqConsumerSupport support = new MqConsumerSupport(new ObjectMapper()
            .registerModule(new JavaTimeModule()).registerModule(new MarketingJacksonModule()), deadLetters,
            () -> 1L, Clock.systemUTC(), meters, mock(ObjectProvider.class), mock(ObjectProvider.class));

    record Payload(Long id) {
    }

    private static MessageExt message(String body, int reconsumeTimes) {
        MessageExt message = new MessageExt();
        message.setTopic("MKT_TEST");
        message.setTags("T");
        message.setKeys("k-1");
        message.setMsgId("msg-1");
        message.setBody(body.getBytes(StandardCharsets.UTF_8));
        message.setReconsumeTimes(reconsumeTimes);
        return message;
    }

    private static final String BODY = "{\"eventId\":\"9\",\"eventType\":\"T\",\"schemaVersion\":1,"
            + "\"payload\":{\"id\":\"42\"}}";

    @Test
    void handlesParsedEnvelope() {
        AtomicReference<MqEnvelope<Payload>> received = new AtomicReference<>();
        support.consume("GID_T", 5, message(BODY, 0), Payload.class, received::set);

        assertThat(received.get().payload().id()).isEqualTo(42L);
        assertThat(received.get().eventId()).isEqualTo(9L);
        verify(deadLetters, never()).insert(any());
    }

    @Test
    void failuresAreRetriedUntilTheLastAttempt() {
        assertThatThrownBy(() -> support.consume("GID_T", 5, message(BODY, 4), Payload.class, e -> {
            throw new IllegalStateException("db down");
        })).isInstanceOf(IllegalStateException.class);
        verify(deadLetters, never()).insert(any());

        support.consume("GID_T", 5, message(BODY, 5), Payload.class, e -> {
            throw new IllegalStateException("db down");
        });
        ArgumentCaptor<DeadLetter> captor = ArgumentCaptor.forClass(DeadLetter.class);
        verify(deadLetters).insert(captor.capture());
        assertThat(captor.getValue().getConsumerGroup()).isEqualTo("GID_T");
        assertThat(captor.getValue().getMsgKey()).isEqualTo("k-1");
        assertThat(captor.getValue().getReconsumeTimes()).isEqualTo(5);
        assertThat(captor.getValue().getErrorMessage()).contains("db down");
        assertThat(meters.counter("mkt_dlq_messages_total", "group", "GID_T").count()).isEqualTo(1);
    }

    @Test
    void nonRetryableAndUnreadableMessagesGoStraightToTheDlq() {
        support.consume("GID_T", 5, message(BODY, 0), Payload.class, e -> {
            throw new NonRetryableMessageException("no such thing");
        });
        support.consume("GID_T", 5, message("not json", 0), Payload.class, e -> { });
        support.consume("GID_T", 5, message("{\"eventId\":\"1\"}", 0), Payload.class, e -> { });

        verify(deadLetters, org.mockito.Mockito.times(3)).insert(any());
    }

    @Test
    void dlqWriteFailureIsRethrownSoRocketMqKeepsTheMessage() {
        org.mockito.Mockito.doThrow(new IllegalStateException("db down")).when(deadLetters).insert(any());

        assertThatThrownBy(() -> support.consume("GID_T", 5, message("not json", 0), Payload.class, e -> { }))
                .isInstanceOf(IllegalStateException.class);
    }
}
