package com.example.marketing.api.audience;

import java.util.List;

/**
 * Payload of {@code MKT_AUDIENCE_PROFILE_CHANGED} (docs/design/04-mq.md section 4.2): the data of these users
 * changed in {@code mkt_audience}; the sync consumer reads their current state (ADR-0008).
 */
public record UserProfileChangedEvent(List<Long> userIds) {

    public static final int MAX_USERS = 500;
}
