package com.example.marketing.reach.domain.task;

/**
 * Conversion goal of a task (PRD 6.17 rule 3).
 */
public enum ConversionGoal {
    NONE,
    /** Participation in the task's goal campaign. */
    CAMPAIGN_PARTICIPATION,
    /** Any paid order. */
    ORDER_PAID
}
