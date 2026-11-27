package com.example.marketing.reach.domain.setting;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.template.Channel;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Daily caps per user (PRD 6.12): a global cap over APP_PUSH + SMS + EMAIL and one cap per channel; IN_APP has
 * its own cap and does not count toward the global one. A channel cap may not exceed the global cap.
 */
public record FrequencyCap(int global, Map<Channel, Integer> channels) {

    public static final int MAX = 100;

    public FrequencyCap {
        if (global < 0 || global > MAX) {
            throw invalid("global", "must be 0-" + MAX);
        }
        if (channels == null) {
            throw invalid("channels", "are required");
        }
        Map<Channel, Integer> copy = new EnumMap<>(Channel.class);
        for (Channel channel : Channel.values()) {
            Integer cap = channels.get(channel);
            if (cap == null || cap < 0 || cap > MAX) {
                throw invalid(channel.name(), "must be 0-" + MAX);
            }
            if (channel.countsTowardGlobalCap() && cap > global) {
                throw invalid(channel.name(), "cannot exceed the global cap " + global);
            }
            copy.put(channel, cap);
        }
        channels = Map.copyOf(copy);
    }

    public int cap(Channel channel) {
        return channels.get(channel);
    }

    private static BizException invalid(String field, String message) {
        return new BizException(ReachErrorCode.SETTING_INVALID, field + " " + message,
                List.of(new FieldViolation(field, message)));
    }
}
