package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.execution.ShardStatus;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code reach_shard}.
 */
@Getter
@Setter
public class ShardPO {

    private Long id;
    private Long executionId;
    private int shardNo;
    private Long startAfter;
    private int userCount;
    private ShardStatus status;
    private Instant processedAt;
    private Instant createdAt;
}
