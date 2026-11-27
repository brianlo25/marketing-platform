package com.example.marketing.api.campaign;

import java.time.Instant;

/**
 * Response of {@code GET /internal/v1/campaigns/{id}/brief} (docs/design/03-api.md section 1.4); reach-service
 * uses it to validate a task's conversion-goal campaign.
 */
public record CampaignBrief(Long id, String name, String status, Instant startAt, Instant endAt) {
}
