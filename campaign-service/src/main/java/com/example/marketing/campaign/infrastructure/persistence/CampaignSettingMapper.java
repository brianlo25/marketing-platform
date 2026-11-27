package com.example.marketing.campaign.infrastructure.persistence;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/CampaignSettingMapper.xml}.
 */
@Mapper
public interface CampaignSettingMapper {

    /**
     * @return the JSON value, or {@code null} when the key is not configured
     */
    String findValue(@Param("key") String key);

    /**
     * Inserts the key or updates its value ({@code uk_setting_key}).
     */
    int upsert(@Param("id") long id, @Param("key") String key, @Param("value") String value,
               @Param("updatedBy") String updatedBy, @Param("now") java.time.Instant now);
}
