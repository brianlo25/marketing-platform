package com.example.marketing.audience.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/UserSyncJobMapper.xml}.
 */
@Mapper
public interface UserSyncJobMapper {

    int insert(UserSyncJobPO job);

    UserSyncJobPO findById(@Param("id") long id);

    List<UserSyncJobPO> findUnfinished();

    int claim(@Param("id") long id, @Param("staleBefore") Instant staleBefore, @Param("now") Instant now);

    int progress(@Param("id") long id, @Param("cursorId") long cursorId, @Param("syncedCount") int syncedCount,
                 @Param("now") Instant now);

    int finish(@Param("id") long id, @Param("status") String status, @Param("errorMessage") String errorMessage,
               @Param("now") Instant now);
}
