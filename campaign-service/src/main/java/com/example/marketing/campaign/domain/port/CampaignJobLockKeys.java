package com.example.marketing.campaign.domain.port;

/**
 * Lock key naming for scheduled jobs; keeps Redis key formats inside infrastructure ({@code RedisKeys}).
 */
public interface CampaignJobLockKeys {

    String lockKey(String jobName);

    /**
     * Lock of one campaign's reconciliation.
     */
    String reconcileLockKey(long campaignId);
}
