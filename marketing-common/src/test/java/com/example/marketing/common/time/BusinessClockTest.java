package com.example.marketing.common.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class BusinessClockTest {

    @Test
    void businessDayRollsOverAtTaipeiMidnight() {
        // 2026-11-11 15:59:59.999Z is 23:59:59.999 in Taipei; one millisecond later is the next business day
        assertThat(BusinessClock.bizDate(Instant.parse("2026-11-11T15:59:59.999Z")))
                .isEqualTo(LocalDate.of(2026, 11, 11));
        assertThat(BusinessClock.bizDate(Instant.parse("2026-11-11T16:00:00Z")))
                .isEqualTo(LocalDate.of(2026, 11, 12));
    }

    @Test
    void dayBoundariesAreExpressedInUtc() {
        LocalDate day = LocalDate.of(2026, 11, 11);

        assertThat(BusinessClock.startOfDay(day)).isEqualTo(Instant.parse("2026-11-10T16:00:00Z"));
        assertThat(BusinessClock.endOfDayExclusive(day)).isEqualTo(Instant.parse("2026-11-11T16:00:00Z"));
    }

    @Test
    void todayUsesInjectedClock() {
        BusinessClock clock = new BusinessClock(Clock.fixed(Instant.parse("2026-12-31T17:00:00Z"), ZoneOffset.UTC));

        assertThat(clock.today()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(BusinessClock.dateKey(clock.today())).isEqualTo("20270101");
    }
}
