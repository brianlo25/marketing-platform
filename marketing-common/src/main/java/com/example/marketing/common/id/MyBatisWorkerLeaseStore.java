package com.example.marketing.common.id;

import java.time.Duration;
import java.util.Objects;

/**
 * {@link WorkerLeaseStore} on the service's own MySQL schema, table {@code id_worker_lease} (ADR-0012).
 *
 * <ul>
 *   <li>Acquire: insert the row if absent, otherwise take it over only if its lease has expired.</li>
 *   <li>Renew: extend the row if it is ours; if the row is gone, insert it again (reclaim); if another owner holds
 *       it, report {@link Renewal#TAKEN}. A row that expired but was not taken over is still ours and is simply
 *       extended: the instance stopped generating IDs once it went stale, so resuming cannot overlap.</li>
 * </ul>
 * Each step is one conditional single-row statement, so two instances can never both succeed for the same ID.
 */
public class MyBatisWorkerLeaseStore implements WorkerLeaseStore {

    private final WorkerLeaseMapper mapper;

    public MyBatisWorkerLeaseStore(WorkerLeaseMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public boolean acquire(int workerId, String owner, Duration ttl) {
        long ttlMillis = ttl.toMillis();
        return mapper.insertIfAbsent(workerId, owner, ttlMillis) == 1
                || mapper.takeOverExpired(workerId, owner, ttlMillis) == 1;
    }

    @Override
    public Renewal renew(int workerId, String owner, Duration ttl) {
        long ttlMillis = ttl.toMillis();
        if (mapper.extend(workerId, owner, ttlMillis) == 1) {
            return Renewal.RENEWED;
        }
        // not ours: either the row is gone (reclaim it) or another owner holds it (never take it)
        return mapper.insertIfAbsent(workerId, owner, ttlMillis) == 1 ? Renewal.RECLAIMED : Renewal.TAKEN;
    }

    @Override
    public void release(int workerId, String owner) {
        mapper.release(workerId, owner);
    }
}
