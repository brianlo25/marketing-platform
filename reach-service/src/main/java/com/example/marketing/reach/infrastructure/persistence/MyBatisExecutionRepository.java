package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.execution.Execution;
import com.example.marketing.reach.domain.execution.ExecutionRepository;
import com.example.marketing.reach.domain.execution.ExecutionStatus;
import com.example.marketing.reach.domain.execution.Shard;
import com.example.marketing.reach.domain.execution.ShardStatus;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link ExecutionRepository}.
 */
@Repository
public class MyBatisExecutionRepository implements ExecutionRepository {

    private final ExecutionMapper mapper;
    private final ReachPersistenceConverter converter;

    public MyBatisExecutionRepository(ExecutionMapper mapper, ReachPersistenceConverter converter) {
        this.mapper = mapper;
        this.converter = converter;
    }

    @Override
    public boolean insert(Execution execution) {
        try {
            mapper.insert(converter.toPO(execution));
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public boolean update(Execution execution, int expectedVersion) {
        return mapper.update(converter.toPO(execution), expectedVersion) == 1;
    }

    @Override
    public Optional<Execution> findById(long id) {
        return Optional.ofNullable(mapper.findById(id)).map(converter::toDomain);
    }

    @Override
    public Optional<Execution> findByTaskId(long taskId) {
        return Optional.ofNullable(mapper.findByTaskId(taskId)).map(converter::toDomain);
    }

    @Override
    public List<Execution> findByStatus(ExecutionStatus status, int limit) {
        return mapper.findByStatus(status, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public List<Execution> findCompletable(int limit) {
        return mapper.findCompletable(limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public List<Long> findResumable(int limit) {
        return mapper.findResumable(limit);
    }

    @Override
    public void insertShard(Shard shard) {
        mapper.insertShard(converter.toPO(shard));
    }

    @Override
    public Optional<Shard> findShard(long executionId, int shardNo) {
        return Optional.ofNullable(mapper.findShard(executionId, shardNo)).map(converter::toDomain);
    }

    @Override
    public List<Shard> findShards(long executionId, ShardStatus status, int limit) {
        return mapper.findShards(executionId, status, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public Map<ShardStatus, Integer> countShards(long executionId) {
        Map<ShardStatus, Integer> counts = new EnumMap<>(ShardStatus.class);
        for (ShardStatus status : ShardStatus.values()) {
            counts.put(status, 0);
        }
        for (Map<String, Object> row : mapper.countShards(executionId)) {
            Object status = row.getOrDefault("status", row.get("STATUS"));
            Object total = row.getOrDefault("total", row.get("TOTAL"));
            counts.put(ShardStatus.valueOf(status.toString()), ((Number) total).intValue());
        }
        return counts;
    }

    @Override
    public boolean completeShard(long executionId, int shardNo, Instant now) {
        if (mapper.moveShard(executionId, shardNo, ShardStatus.PENDING, ShardStatus.DONE, now) != 1) {
            return false;
        }
        mapper.incrementShardDone(executionId, now);
        return true;
    }

    @Override
    public boolean suspendShard(long executionId, int shardNo, Instant now) {
        return mapper.moveShard(executionId, shardNo, ShardStatus.PENDING, ShardStatus.SUSPENDED, now) == 1;
    }

    @Override
    public boolean resumeShard(long shardId, Instant now) {
        return mapper.resumeShard(shardId, now) == 1;
    }
}
