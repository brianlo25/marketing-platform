package com.example.marketing.reach.infrastructure.redis;

import com.example.marketing.reach.domain.port.ReachLockKeys;
import org.springframework.stereotype.Component;

/**
 * Lock keys from {@link RedisKeys}.
 */
@Component
public class RedisReachLockKeys implements ReachLockKeys {

    @Override
    public String taskScheduler() {
        return RedisKeys.jobLock("task-scheduler");
    }

    @Override
    public String retryCompensation() {
        return RedisKeys.jobLock("retry-compensation-job");
    }

    @Override
    public String deferredCompensation() {
        return RedisKeys.jobLock("deferred-compensation-job");
    }

    @Override
    public String execution(long executionId) {
        return RedisKeys.executionLock(executionId);
    }
}
