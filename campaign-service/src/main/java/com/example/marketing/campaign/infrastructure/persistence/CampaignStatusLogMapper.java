package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.model.CampaignAction;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/CampaignStatusLogMapper.xml}.
 */
@Mapper
public interface CampaignStatusLogMapper {

    int insert(CampaignStatusLogPO log);

    List<CampaignStatusLogPO> findByCampaignId(@Param("campaignId") long campaignId);

    CampaignAction findLastAction(@Param("campaignId") long campaignId);
}
