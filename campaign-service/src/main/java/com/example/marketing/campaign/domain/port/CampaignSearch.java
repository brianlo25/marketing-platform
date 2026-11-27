package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.PlayType;
import java.time.Instant;

/**
 * Admin list filters (PRD CMP-002); {@code null} means no filter. {@code keyword} matches the name.
 */
public record CampaignSearch(CampaignStatus status, PlayType playType, Instant startFrom, Instant startTo,
                             String keyword) {
}
