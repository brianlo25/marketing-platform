package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.execution.ExecutionStatus;
import com.example.marketing.reach.domain.execution.ShardStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/ExecutionMapper.xml}.
 */
@Mapper
public interface ExecutionMapper {

    int insert(ExecutionPO execution);

    /** Updates everything except {@code shard_done}, which shard consumers increment concurrently. */
    int update(@Param("e") ExecutionPO execution, @Param("expectedVersion") int expectedVersion);

    ExecutionPO findById(@Param("id") long id);

    ExecutionPO findByTaskId(@Param("taskId") long taskId);

    List<ExecutionPO> findByStatus(@Param("status") ExecutionStatus status, @Param("limit") int limit);

    List<ExecutionPO> findCompletable(@Param("limit") int limit);

    List<Long> findResumable(@Param("limit") int limit);

    int incrementShardDone(@Param("id") long id, @Param("now") Instant now);

    int insertShard(ShardPO shard);

    ShardPO findShard(@Param("executionId") long executionId, @Param("shardNo") int shardNo);

    List<ShardPO> findShards(@Param("executionId") long executionId, @Param("status") ShardStatus status,
                             @Param("limit") int limit);

    List<Map<String, Object>> countShards(@Param("executionId") long executionId);

    int moveShard(@Param("executionId") long executionId, @Param("shardNo") int shardNo,
                  @Param("from") ShardStatus from, @Param("to") ShardStatus to, @Param("now") Instant now);

    int resumeShard(@Param("id") long id, @Param("now") Instant now);
}
