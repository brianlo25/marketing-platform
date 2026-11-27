package com.example.marketing.campaign.infrastructure.persistence;

import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/CampaignPrizeMapper.xml}.
 */
@Mapper
public interface CampaignPrizeMapper {

    /**
     * Batch insert; callers keep batches small (a campaign has at most 10 prizes).
     */
    int insertBatch(@Param("prizes") List<CampaignPrizePO> prizes);

    List<CampaignPrizePO> findByCampaignId(@Param("campaignId") long campaignId);

    List<CampaignPrizePO> findByCampaignIds(@Param("campaignIds") Collection<Long> campaignIds);

    int deleteByCampaignId(@Param("campaignId") long campaignId);

    int updateUnitCost(@Param("p") CampaignPrizePO prize);
}
