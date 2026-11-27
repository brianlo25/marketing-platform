package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.model.StatusChange;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * PO ↔ domain conversion.
 */
@Mapper
public interface CampaignPersistenceConverter {

    Campaign toDomain(CampaignPO campaign, List<CampaignPrizePO> prizes);

    Prize toDomain(CampaignPrizePO prize);

    CampaignPO toPO(Campaign campaign);

    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "version", ignore = true)
    CampaignPrizePO toPO(Prize prize);

    @Mapping(target = "id", source = "id")
    @Mapping(target = "campaignId", source = "change.campaignId")
    @Mapping(target = "fromStatus", source = "change.from")
    @Mapping(target = "toStatus", source = "change.to")
    @Mapping(target = "action", source = "change.action")
    @Mapping(target = "operatorType", source = "change.operatorType")
    @Mapping(target = "operatorId", source = "change.operatorId")
    @Mapping(target = "reason", source = "change.reason")
    @Mapping(target = "createdAt", source = "change.at")
    CampaignStatusLogPO toPO(Long id, StatusChange change);

    default StatusChange toDomain(CampaignStatusLogPO log) {
        return new StatusChange(log.getCampaignId(), log.getFromStatus(), log.getToStatus(), log.getAction(),
                log.getOperatorType(), log.getOperatorId(), log.getReason(), log.getCreatedAt());
    }
}
