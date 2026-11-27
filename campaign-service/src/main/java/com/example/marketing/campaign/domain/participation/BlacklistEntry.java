package com.example.marketing.campaign.domain.participation;

import java.time.Instant;

/**
 * Participation blacklist entry (PRD CMP-403).
 *
 * @param expireAt {@code null} = permanent
 */
public record BlacklistEntry(long id, BlacklistType type, String value, String reason, Instant expireAt,
                             String createdBy, Instant createdAt, Instant updatedAt) {

    public boolean isActive(Instant now) {
        return expireAt == null || expireAt.isAfter(now);
    }

    public enum BlacklistType {
        USER,
        IP,
        DEVICE
    }
}
