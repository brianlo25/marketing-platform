package com.example.marketing.campaign.domain.model;

/**
 * Audience version (DYNAMIC) or snapshot (STATIC) locked for a campaign on submit (PRD 6.1, 6.3).
 */
public record AudienceLock(AudienceType type, Integer versionNo, Long snapshotId) {
}
