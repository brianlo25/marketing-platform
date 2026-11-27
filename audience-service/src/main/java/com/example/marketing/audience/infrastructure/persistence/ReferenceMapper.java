package com.example.marketing.audience.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/ReferenceMapper.xml}.
 */
@Mapper
public interface ReferenceMapper {

    int upsert(ReferencePO reference);

    int release(@Param("audienceId") long audienceId, @Param("refType") String refType, @Param("refId") long refId,
                @Param("now") Instant now);

    int countActive(@Param("audienceId") long audienceId);

    List<ReferencePO> listByAudience(@Param("audienceId") long audienceId);

    int countActiveBySnapshot(@Param("snapshotId") long snapshotId);
}
