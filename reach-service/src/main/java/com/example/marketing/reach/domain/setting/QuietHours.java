package com.example.marketing.reach.domain.setting;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.common.time.BusinessClock;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Global quiet hours (PRD 6.13), in Asia/Taipei: {@code [start, end)}, wrapping midnight when start is after end
 * (default 22:00–08:00). Only the listed channels are affected (default APP_PUSH and SMS). Deferred messages go
 * out at the end plus a random spread of up to {@code deferJitterMinutes}.
 */
public record QuietHours(LocalTime start, LocalTime end, Set<Channel> channels, int deferJitterMinutes) {

    public static final int MAX_JITTER_MINUTES = 120;

    public QuietHours {
        if (start == null || end == null) {
            throw invalid("start", "start and end are required (HH:mm)");
        }
        channels = channels == null || channels.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(channels));
        if (deferJitterMinutes < 0 || deferJitterMinutes > MAX_JITTER_MINUTES) {
            throw invalid("deferJitterMinutes", "must be 0-" + MAX_JITTER_MINUTES);
        }
    }

    public static QuietHours of(String start, String end, Set<Channel> channels, int deferJitterMinutes) {
        try {
            return new QuietHours(LocalTime.parse(start), LocalTime.parse(end), channels, deferJitterMinutes);
        } catch (DateTimeParseException | NullPointerException e) {
            throw invalid("start", "start and end must be HH:mm");
        }
    }

    public boolean applies(Channel channel) {
        return channels.contains(channel) && !start.equals(end);
    }

    /**
     * @return the end of the quiet period {@code now} falls in, or empty when it is not quiet
     */
    public Optional<Instant> quietUntil(Instant now) {
        if (start.equals(end)) {
            return Optional.empty();
        }
        ZonedDateTime local = now.atZone(BusinessClock.ZONE);
        LocalTime time = local.toLocalTime();
        LocalDate today = local.toLocalDate();
        boolean wraps = start.isAfter(end);
        if (!wraps) {
            if (!time.isBefore(start) && time.isBefore(end)) {
                return Optional.of(today.atTime(end).atZone(BusinessClock.ZONE).toInstant());
            }
            return Optional.empty();
        }
        if (!time.isBefore(start)) {
            return Optional.of(today.plusDays(1).atTime(end).atZone(BusinessClock.ZONE).toInstant());
        }
        if (time.isBefore(end)) {
            return Optional.of(today.atTime(end).atZone(BusinessClock.ZONE).toInstant());
        }
        return Optional.empty();
    }

    /**
     * @param randomMinuteFraction a number in {@code [0, 1)} that spreads the send time
     */
    public Instant deferredSendAt(Instant quietEnd, double randomMinuteFraction) {
        long spreadSeconds = (long) (deferJitterMinutes * 60L * randomMinuteFraction);
        return quietEnd.plusSeconds(spreadSeconds);
    }

    private static BizException invalid(String field, String message) {
        return new BizException(ReachErrorCode.SETTING_INVALID, field + " " + message,
                List.of(new FieldViolation(field, message)));
    }
}
