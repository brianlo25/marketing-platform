package com.example.marketing.reach.domain.setting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.common.error.BizException;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Quiet hours and frequency cap settings (PRD 6.12, 6.13). Times are Asia/Taipei (UTC+8).
 */
class ReachSettingRulesTest {

    private static final QuietHours NIGHT = QuietHours.of("22:00", "08:00", Set.of(Channel.APP_PUSH, Channel.SMS),
            30);

    @Test
    void quietHoursWrapMidnightInTaipei() {
        // 23:30 Taipei = 15:30 UTC → quiet until 08:00 next day = 00:00 UTC
        assertThat(NIGHT.quietUntil(Instant.parse("2026-11-28T15:30:00Z")))
                .contains(Instant.parse("2026-11-29T00:00:00Z"));
        // 07:59 Taipei = 23:59 UTC the day before → quiet until 08:00 the same Taipei day
        assertThat(NIGHT.quietUntil(Instant.parse("2026-11-27T23:59:00Z")))
                .contains(Instant.parse("2026-11-28T00:00:00Z"));
        // 08:00 and 21:59 Taipei are not quiet; 22:00 is
        assertThat(NIGHT.quietUntil(Instant.parse("2026-11-28T00:00:00Z"))).isEmpty();
        assertThat(NIGHT.quietUntil(Instant.parse("2026-11-28T13:59:00Z"))).isEmpty();
        assertThat(NIGHT.quietUntil(Instant.parse("2026-11-28T14:00:00Z"))).isPresent();

        assertThat(NIGHT.applies(Channel.APP_PUSH)).isTrue();
        assertThat(NIGHT.applies(Channel.EMAIL)).isFalse();
        assertThat(NIGHT.applies(Channel.IN_APP)).isFalse();
    }

    @Test
    void sameDayWindowsAndDeferralSpread() {
        QuietHours lunch = QuietHours.of("12:00", "13:00", Set.of(Channel.SMS), 0);
        assertThat(lunch.quietUntil(Instant.parse("2026-11-28T04:30:00Z")))
                .contains(Instant.parse("2026-11-28T05:00:00Z"));
        assertThat(lunch.quietUntil(Instant.parse("2026-11-28T05:00:00Z"))).isEmpty();
        assertThat(QuietHours.of("09:00", "09:00", Set.of(Channel.SMS), 0).applies(Channel.SMS))
                .as("empty window").isFalse();

        Instant end = Instant.parse("2026-11-29T00:00:00Z");
        assertThat(NIGHT.deferredSendAt(end, 0)).isEqualTo(end);
        assertThat(NIGHT.deferredSendAt(end, 0.5)).isEqualTo(end.plusSeconds(900));
        assertThat(NIGHT.deferredSendAt(end, 0.9999)).isBefore(end.plusSeconds(1800));
        assertThatThrownBy(() -> QuietHours.of("25:00", "08:00", Set.of(), 0)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> QuietHours.of("22:00", "08:00", Set.of(), 500)).isInstanceOf(BizException.class);
    }

    @Test
    void channelCapsCannotExceedTheGlobalCap() {
        FrequencyCap cap = new FrequencyCap(3, Map.of(Channel.APP_PUSH, 2, Channel.SMS, 1, Channel.EMAIL, 1,
                Channel.IN_APP, 5));
        assertThat(cap.cap(Channel.IN_APP)).as("in-app is independent of the global cap").isEqualTo(5);
        assertThatThrownBy(() -> new FrequencyCap(3, Map.of(Channel.APP_PUSH, 4, Channel.SMS, 1, Channel.EMAIL, 1,
                Channel.IN_APP, 5))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> new FrequencyCap(3, Map.of(Channel.APP_PUSH, 2))).isInstanceOf(BizException.class);
    }
}
