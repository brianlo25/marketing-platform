package com.example.marketing.api.reach;

import java.util.List;

/**
 * Payload of {@code MKT_REACH_RECORD_CHANGED} (docs/design/04-mq.md section 4.2): the state of these messages
 * changed in {@code mkt_reach}; the sync consumer reads them and refreshes {@code mkt_reach_record} (ADR-0008).
 */
public record ReachRecordChangedEvent(List<Long> messageIds) {

    public static final int MAX_MESSAGES = 500;
    public static final String TAG = "RECORD";
}
