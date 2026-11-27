package com.example.marketing.common.id;

/**
 * Supplies the Snowflake worker ID of this instance.
 */
public interface WorkerIdProvider {

    /**
     * @return worker ID in {@code [0, 1023]}
     * @throws IllegalStateException when the instance no longer owns a valid worker ID
     */
    int workerId();
}
