package com.example.marketing.common.time;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Time source for business rules. Data is stored in UTC; the business day (daily limits, frequency caps,
 * quiet hours) is computed in {@code Asia/Taipei} (PRD 6.19).
 */
public final class BusinessClock {

    public static final ZoneId ZONE = ZoneId.of("Asia/Taipei");
    private static final DateTimeFormatter DATE_KEY = DateTimeFormatter.BASIC_ISO_DATE;

    private final Clock clock;

    public BusinessClock(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public static BusinessClock system() {
        return new BusinessClock(Clock.systemUTC());
    }

    public Instant now() {
        return clock.instant();
    }

    public LocalDate today() {
        return bizDate(now());
    }

    public static LocalDate bizDate(Instant instant) {
        return instant.atZone(ZONE).toLocalDate();
    }

    /**
     * @return first instant of the business day
     */
    public static Instant startOfDay(LocalDate bizDate) {
        return bizDate.atStartOfDay(ZONE).toInstant();
    }

    /**
     * @return first instant of the next business day (exclusive end of {@code bizDate})
     */
    public static Instant endOfDayExclusive(LocalDate bizDate) {
        return startOfDay(bizDate.plusDays(1));
    }

    /**
     * @return {@code yyyyMMdd}, the date segment used in Redis keys
     */
    public static String dateKey(LocalDate bizDate) {
        return DATE_KEY.format(bizDate);
    }
}
