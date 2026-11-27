package com.example.marketing.audience.infrastructure.redis;

import com.example.marketing.audience.domain.port.AudienceLockKeys;
import org.springframework.stereotype.Component;

/**
 * {@link AudienceLockKeys} backed by {@link RedisKeys}.
 */
@Component
public class RedisAudienceLockKeys implements AudienceLockKeys {

    @Override
    public String job(String jobName) {
        return RedisKeys.jobLock(jobName);
    }

    @Override
    public String snapshot(long snapshotId) {
        return RedisKeys.snapshotLock(snapshotId);
    }
}
