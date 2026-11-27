package com.example.marketing.campaign.interfaces.dto;

import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.PreheatStatus;

/**
 * Result of a status-changing API (submit, approve, …): the campaign's current state.
 */
public record CampaignStatusResponse(Long id, CampaignStatus status, PreheatStatus preheatStatus, int version) {
}
