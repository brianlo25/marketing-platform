package com.example.marketing.reach.domain.setting;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.template.Channel;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Sends per second for each channel (PRD 6.18). Every channel needs a rate of 1 to {@link #MAX_RATE}.
 */
public record ChannelRateLimits(Map<Channel, Integer> rates) {

    public static final int MAX_RATE = 100_000;

    public ChannelRateLimits {
        if (rates == null) {
            throw invalid("rates", "are required");
        }
        Map<Channel, Integer> copy = new EnumMap<>(Channel.class);
        for (Channel channel : Channel.values()) {
            Integer rate = rates.get(channel);
            if (rate == null || rate < 1 || rate > MAX_RATE) {
                throw invalid(channel.name(), "must be 1-" + MAX_RATE);
            }
            copy.put(channel, rate);
        }
        rates = Map.copyOf(copy);
    }

    public int rate(Channel channel) {
        return rates.get(channel);
    }

    private static BizException invalid(String field, String message) {
        return new BizException(ReachErrorCode.SETTING_INVALID, field + " " + message,
                List.of(new FieldViolation(field, message)));
    }
}
