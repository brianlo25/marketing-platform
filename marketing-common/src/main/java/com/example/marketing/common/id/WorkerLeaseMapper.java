package com.example.marketing.common.id;

import org.apache.ibatis.annotations.Param;

/**
 * MyBatis mapper for {@code id_worker_lease} (ADR-0012); SQL in {@code resources/mapper/common/WorkerLeaseMapper.xml}.
 * Expiry times come from the database clock ({@code UTC_TIMESTAMP(3)}). Every statement runs on its own (no
 * surrounding transaction); the single-row conditions make each one atomic.
 */
public interface WorkerLeaseMapper {

    /**
     * @return 1 if the row was created (nobody had this worker ID), 0 if a row exists
     */
    int insertIfAbsent(@Param("workerId") int workerId, @Param("owner") String owner,
                       @Param("ttlMillis") long ttlMillis);

    /**
     * @return 1 if the lease had expired and now belongs to {@code owner}, otherwise 0
     */
    int takeOverExpired(@Param("workerId") int workerId, @Param("owner") String owner,
                        @Param("ttlMillis") long ttlMillis);

    /**
     * @return 1 if {@code owner} holds the lease (it was extended), otherwise 0
     */
    int extend(@Param("workerId") int workerId, @Param("owner") String owner, @Param("ttlMillis") long ttlMillis);

    int release(@Param("workerId") int workerId, @Param("owner") String owner);

    /**
     * Diagnostics and tests: the current owner, or {@code null}.
     */
    String findOwner(@Param("workerId") int workerId);
}
