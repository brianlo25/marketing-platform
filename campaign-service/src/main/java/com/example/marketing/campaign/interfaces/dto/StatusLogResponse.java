package com.example.marketing.campaign.interfaces.dto;

import com.example.marketing.campaign.domain.model.CampaignAction;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.OperatorType;
import java.time.Instant;

/**
 * One entry of the campaign status history (PRD CMP-009).
 */
public record StatusLogResponse(Long id, CampaignStatus fromStatus, CampaignStatus toStatus, CampaignAction action,
                                OperatorType operatorType, String operatorId, String reason, Instant createdAt) {
}
