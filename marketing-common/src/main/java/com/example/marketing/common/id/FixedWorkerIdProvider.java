package com.example.marketing.common.id;

/**
 * Worker ID from configuration ({@code mkt.id.worker-id}); for tests and single-instance tools.
 */
public final class FixedWorkerIdProvider implements WorkerIdProvider {

    private final int workerId;

    public FixedWorkerIdProvider(int workerId) {
        if (workerId < 0 || workerId > SnowflakeIdGenerator.MAX_WORKER_ID) {
            throw new IllegalArgumentException("workerId must be in [0, " + SnowflakeIdGenerator.MAX_WORKER_ID + "]");
        }
        this.workerId = workerId;
    }

    @Override
    public int workerId() {
        return workerId;
    }
}
