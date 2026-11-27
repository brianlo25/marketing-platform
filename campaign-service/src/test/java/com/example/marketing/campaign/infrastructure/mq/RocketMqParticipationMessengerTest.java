package com.example.marketing.campaign.infrastructure.mq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.marketing.campaign.domain.participation.JournalEntry;
import com.example.marketing.campaign.domain.port.ParticipationCache;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Broker check-back of the participation transaction (ADR-0002).
 */
class RocketMqParticipationMessengerTest {

    private static final Instant NOW = Instant.parse("2026-11-11T02:00:00Z");

    private final ParticipationCache cache = mock(ParticipationCache.class);

    @SuppressWarnings("unchecked")
    private final RocketMqParticipationMessenger messenger = new RocketMqParticipationMessenger(cache,
            new ObjectMapper(), mock(ObjectProvider.class), mock(ObjectProvider.class),
            Clock.fixed(NOW, ZoneOffset.UTC), "localhost:9876", Duration.ofSeconds(1));

    private static MessageExt halfMessage(Duration age) {
        MessageExt message = new MessageExt();
        message.setKeys("555");
        message.putUserProperty("campaignId", "77");
        message.setBornTimestamp(NOW.minus(age).toEpochMilli());
        return message;
    }

    @Test
    void commitsWhenTheJournalHasTheDeduction() {
        when(cache.journal(77L, 555L)).thenReturn(Optional.of(new JournalEntry(555L, 1L, 2L, 1, 100L,
                LocalDate.now(), NOW, "key-12345", "COUPON_CLAIM")));

        assertThat(messenger.checkLocalTransaction(halfMessage(Duration.ofMinutes(5))))
                .isEqualTo(LocalTransactionState.COMMIT_MESSAGE);
    }

    @Test
    void waitsWhileTheDeductionMayStillHappen() {
        when(cache.journal(77L, 555L)).thenReturn(Optional.empty());

        assertThat(messenger.checkLocalTransaction(halfMessage(Duration.ofSeconds(5))))
                .isEqualTo(LocalTransactionState.UNKNOW);
    }

    @Test
    void rollsBackWhenNoDeductionAfterTenSeconds() {
        when(cache.journal(77L, 555L)).thenReturn(Optional.empty());

        assertThat(messenger.checkLocalTransaction(halfMessage(Duration.ofSeconds(11))))
                .isEqualTo(LocalTransactionState.ROLLBACK_MESSAGE);
    }

    @Test
    void unknownWhenRedisFails() {
        when(cache.journal(77L, 555L)).thenThrow(new IllegalStateException("redis down"));

        assertThat(messenger.checkLocalTransaction(halfMessage(Duration.ofMinutes(5))))
                .isEqualTo(LocalTransactionState.UNKNOW);
    }
}
