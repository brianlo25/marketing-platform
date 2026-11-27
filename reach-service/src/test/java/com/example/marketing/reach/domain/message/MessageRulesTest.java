package com.example.marketing.reach.domain.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.common.error.BizException;
import com.example.marketing.reach.domain.setting.ChannelRateLimits;
import com.example.marketing.reach.domain.template.Channel;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Message ranks, retry backoff, the report and channel rate limits (PRD 6.11, 6.18, 8.1).
 */
class MessageRulesTest {

    @Test
    void ranksOnlyMoveForwardAndFinalStatesAreFinal() {
        assertThat(MessageStatus.PENDING.rank()).isLessThan(MessageStatus.SENT.rank());
        assertThat(MessageStatus.SENT.rank()).isLessThan(MessageStatus.DELIVERED.rank());
        assertThat(MessageStatus.DELIVERED.rank()).isLessThan(MessageStatus.OPENED.rank());
        assertThat(MessageStatus.OPENED.rank()).isLessThan(MessageStatus.CLICKED.rank());
        assertThat(MessageStatus.FAILED.finalState()).isTrue();
        assertThat(MessageStatus.SKIPPED.finalState()).isTrue();
        assertThat(ReceiptType.parse("CLICKED").target()).isEqualTo(MessageStatus.CLICKED);
        assertThat(ReceiptType.parse("DELIVERY_FAILED").target()).isEqualTo(MessageStatus.FAILED);
        assertThat(ReceiptType.parse("READ")).isNull();
    }

    @Test
    void retriesBackOffOneFourSixteenSeconds() {
        assertThat(RetryPolicy.backoff(1)).contains(Duration.ofSeconds(1));
        assertThat(RetryPolicy.backoff(2)).contains(Duration.ofSeconds(4));
        assertThat(RetryPolicy.backoff(3)).contains(Duration.ofSeconds(16));
        assertThat(RetryPolicy.backoff(4)).isEmpty();
        assertThat(RetryPolicy.backoff(0)).isEmpty();
        ReachMessage message = ReachMessage.builder().expireAt(Instant.parse("2026-11-28T00:00:00Z")).build();
        assertThat(message.expired(Instant.parse("2026-11-27T23:59:59Z"))).isFalse();
        assertThat(message.expired(Instant.parse("2026-11-28T00:00:00Z"))).isTrue();
        assertThat(ReachMessage.batchDedupKey(5, 7)).isEqualTo("B:5:7");
    }

    @Test
    void reportCountsReachedStatesAndRates() {
        List<StatusCount> rows = List.of(
                new StatusCount(MessageStatus.CLICKED, null, 10, 10, 10, 10, 10),
                new StatusCount(MessageStatus.DELIVERED, null, 70, 70, 70, 0, 0),
                new StatusCount(MessageStatus.SENT, null, 10, 10, 0, 0, 0),
                new StatusCount(MessageStatus.FAILED, null, 5, 3, 0, 0, 0),
                new StatusCount(MessageStatus.PENDING, null, 2, 0, 0, 0, 0),
                new StatusCount(MessageStatus.SKIPPED, SkipReason.NO_CONTACT, 3, 0, 0, 0, 0));
        TaskReport report = TaskReport.of(1L, 120, rows, 0, BigDecimal.ZERO, Instant.EPOCH);
        assertThat(report.dispatched()).isEqualTo(100);
        assertThat(report.sent()).as("SENT and beyond, including delivery failures").isEqualTo(93);
        assertThat(report.delivered()).isEqualTo(80);
        assertThat(report.opened()).isEqualTo(10);
        assertThat(report.failed()).isEqualTo(5);
        assertThat(report.pending()).isEqualTo(2);
        assertThat(report.skipped()).containsEntry(SkipReason.NO_CONTACT, 3L).containsEntry(SkipReason.EXPIRED, 0L);
        assertThat(report.rates().deliveryRate()).isEqualByComparingTo("0.8602");
        assertThat(report.rates().ctr()).isEqualByComparingTo("0.1250");
        assertThat(TaskReport.of(1L, 0, List.of(), 0, BigDecimal.ZERO, Instant.EPOCH).rates().openRate())
                .isEqualByComparingTo("0");
    }

    @Test
    void everyChannelNeedsAPositiveRate() {
        assertThatThrownBy(() -> new ChannelRateLimits(Map.of(Channel.SMS, 10))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> new ChannelRateLimits(Map.of(Channel.SMS, 0, Channel.EMAIL, 1, Channel.APP_PUSH, 1,
                Channel.IN_APP, 1))).isInstanceOf(BizException.class);
        assertThat(new ChannelRateLimits(Map.of(Channel.SMS, 50, Channel.EMAIL, 100, Channel.APP_PUSH, 500,
                Channel.IN_APP, 1000)).rate(Channel.SMS)).isEqualTo(50);
    }
}
