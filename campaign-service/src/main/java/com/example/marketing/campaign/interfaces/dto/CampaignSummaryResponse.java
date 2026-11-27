package com.example.marketing.campaign.interfaces.dto;

import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import java.time.Instant;

/**
 * Campaign list item.
 */
public record CampaignSummaryResponse(Long id, String name, PlayType playType, CampaignStatus status,
                                      Instant startAt, Instant endAt, PreheatStatus preheatStatus,
                                      int prizeCount, String createdBy, Instant createdAt, Instant updatedAt,
                                      int version) {
}
