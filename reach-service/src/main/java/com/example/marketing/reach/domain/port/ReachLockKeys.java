package com.example.marketing.reach.domain.port;

/**
 * Distributed lock keys of the reach jobs (docs/design/05-redis-keys.md section 3).
 */
public interface ReachLockKeys {

    String taskScheduler();

    String retryCompensation();

    String deferredCompensation();

    String execution(long executionId);
}
