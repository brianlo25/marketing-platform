package com.example.marketing.common.lock;

import java.util.concurrent.TimeUnit;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

/**
 * {@link JobLock} on Redisson locks. The lease is kept alive by Redisson's watchdog while the task runs and
 * expires on its own if the holder dies.
 */
public class RedissonJobLock implements JobLock {

    private final RedissonClient redisson;

    public RedissonJobLock(RedissonClient redisson) {
        this.redisson = redisson;
    }

    @Override
    public boolean runExclusive(String lockKey, Runnable task) {
        RLock lock = redisson.getLock(lockKey);
        boolean acquired;
        try {
            acquired = lock.tryLock(0, -1, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (!acquired) {
            return false;
        }
        try {
            task.run();
            return true;
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
