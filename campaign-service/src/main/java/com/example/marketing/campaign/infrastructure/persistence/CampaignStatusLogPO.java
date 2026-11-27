package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.model.CampaignAction;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.OperatorType;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code campaign_status_log}.
 */
@Getter
@Setter
public class CampaignStatusLogPO {

    private Long id;
    private Long campaignId;
    private CampaignStatus fromStatus;
    private CampaignStatus toStatus;
    private CampaignAction action;
    private OperatorType operatorType;
    private String operatorId;
    private String reason;
    private Instant createdAt;
}
