package com.example.marketing.reach.infrastructure.persistence;

import java.time.Instant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/SettingMapper.xml}.
 */
@Mapper
public interface SettingMapper {

    String find(@Param("key") String key);

    int upsert(@Param("id") long id, @Param("key") String key, @Param("value") String value,
               @Param("updatedBy") String updatedBy, @Param("now") Instant now);
}
