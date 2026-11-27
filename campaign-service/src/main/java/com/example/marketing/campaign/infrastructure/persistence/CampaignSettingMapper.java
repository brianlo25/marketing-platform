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
}
