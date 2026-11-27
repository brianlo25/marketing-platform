package com.example.marketing.campaign.domain.model;

/**
 * Campaign lifecycle status (PRD 6.1).
 */
public enum CampaignStatus {
    DRAFT,
    PENDING_REVIEW,
    PUBLISHED,
    RUNNING,
    ENDED,
    OFFLINE;

    /**
     * ENDED and OFFLINE accept no further transitions (PRD 6.1 rule 1).
     */
    public boolean isTerminal() {
        return this == ENDED || this == OFFLINE;
    }
}
