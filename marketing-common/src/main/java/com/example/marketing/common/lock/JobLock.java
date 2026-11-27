package com.example.marketing.common.lock;

/**
 * Cluster-wide mutual exclusion for scheduled jobs, so only one replica runs a job at a time
 * (CLAUDE.md section 6.4, PRD CMP-006).
 */
public interface JobLock {

    /**
     * Runs {@code task} if the lock is free; returns immediately otherwise.
     *
     * @param lockKey Redis key of the lock, e.g. {@code mkt:campaign:lock:status-job}
     * @return {@code true} if this caller held the lock and ran the task
     */
    boolean runExclusive(String lockKey, Runnable task);
}
