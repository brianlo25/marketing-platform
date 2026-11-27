package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.participation.BlacklistEntry.BlacklistType;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/BlacklistMapper.xml}.
 */
@Mapper
public interface BlacklistMapper {

    int upsert(BlacklistPO entry);

    BlacklistPO findById(@Param("id") long id);

    BlacklistPO findByTypeValue(@Param("type") BlacklistType type, @Param("value") String value);

    int delete(@Param("id") long id);

    List<BlacklistPO> search(@Param("type") BlacklistType type, @Param("value") String value,
                             @Param("offset") int offset, @Param("limit") int limit);

    int count(@Param("type") BlacklistType type, @Param("value") String value);

    List<BlacklistPO> findActive(@Param("type") BlacklistType type, @Param("now") Instant now);
}
