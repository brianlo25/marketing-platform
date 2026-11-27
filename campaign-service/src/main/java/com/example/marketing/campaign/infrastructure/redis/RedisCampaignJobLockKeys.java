package com.example.marketing.campaign.infrastructure.redis;

import com.example.marketing.campaign.domain.port.CampaignJobLockKeys;
import org.springframework.stereotype.Component;

/**
 * {@code mkt:campaign:lock:{jobName}}.
 */
@Component
public class RedisCampaignJobLockKeys implements CampaignJobLockKeys {

    @Override
    public String lockKey(String jobName) {
        return RedisKeys.jobLock(jobName);
    }

    @Override
    public String reconcileLockKey(long campaignId) {
        return RedisKeys.reconcileLock(campaignId);
    }
}
