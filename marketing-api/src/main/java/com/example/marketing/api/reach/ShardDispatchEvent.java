package com.example.marketing.api.reach;

import java.util.List;

/**
 * {@code MKT_REACH_DISPATCH} tag {@code SHARD} (docs/design/04-mq.md section 4.2): one shard of at most 500 users,
 * written through the outbox with the shard row. Keys: {@code {executionId}:{shardNo}}.
 */
public record ShardDispatchEvent(Long taskId, Long executionId, int shardNo, List<Long> userIds) {

    public static final String TAG = "SHARD";

    public String key() {
        return executionId + ":" + shardNo;
    }
}
