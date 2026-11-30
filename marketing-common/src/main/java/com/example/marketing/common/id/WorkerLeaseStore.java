package com.example.marketing.common.id;

import java.time.Duration;

/**
 * Durable storage of Snowflake worker ID leases (ADR-0012). Expiry is judged by the store's clock, never by the
 * instance's, so instances with skewed clocks still agree on whether a lease has expired.
 */
public interface WorkerLeaseStore {

    /**
     * Takes {@code workerId} if nobody holds it or its lease has expired.
     *
     * @return {@code true} if {@code owner} now holds the lease
     */
    boolean acquire(int workerId, String owner, Duration ttl);

    /**
     * Extends the lease of {@code owner}; takes it back if the lease record is gone; never takes a lease held by
     * another owner.
     */
    Renewal renew(int workerId, String owner, Duration ttl);

    /**
     * Deletes the lease if {@code owner} still holds it.
     */
    void release(int workerId, String owner);

    enum Renewal {
        /** The lease is ours and was extended. */
        RENEWED,
        /** The lease record was gone and was taken back. */
        RECLAIMED,
        /** Another owner holds the lease. */
        TAKEN
    }
}
