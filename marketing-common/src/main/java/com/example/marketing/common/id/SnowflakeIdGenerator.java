package com.example.marketing.common.id;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Snowflake ID: 1 sign bit (0) | 41 bits milliseconds since {@link #EPOCH_MILLIS} | 10 bits worker | 12 bits sequence.
 * See ADR-0004.
 */
public final class SnowflakeIdGenerator implements IdGenerator {

    /**
     * 2026-01-01T00:00:00Z.
     */
    public static final long EPOCH_MILLIS = 1_767_225_600_000L;
    public static final int WORKER_BITS = 10;
    public static final int SEQUENCE_BITS = 12;
    public static final int MAX_WORKER_ID = (1 << WORKER_BITS) - 1;
    static final long SEQUENCE_MASK = (1L << SEQUENCE_BITS) - 1;
    static final long MAX_BACKWARD_MILLIS = 5;

    private final WorkerIdProvider workerIdProvider;
    private final LongSupplier currentMillis;

    private long lastMillis = -1L;
    private long sequence = 0L;

    public SnowflakeIdGenerator(WorkerIdProvider workerIdProvider) {
        this(workerIdProvider, System::currentTimeMillis);
    }

    SnowflakeIdGenerator(WorkerIdProvider workerIdProvider, LongSupplier currentMillis) {
        this.workerIdProvider = Objects.requireNonNull(workerIdProvider, "workerIdProvider");
        this.currentMillis = Objects.requireNonNull(currentMillis, "currentMillis");
    }

    @Override
    public synchronized long nextId() {
        long workerId = workerIdProvider.workerId();
        long now = currentMillis.getAsLong();

        if (now < lastMillis) {
            long backward = lastMillis - now;
            if (backward > MAX_BACKWARD_MILLIS) {
                throw new IllegalStateException("Clock moved backwards by " + backward + " ms, refusing to generate id");
            }
            sleep(backward);
            now = waitUntilAtLeast(lastMillis);
        }

        if (now == lastMillis) {
            sequence = (sequence + 1) & SEQUENCE_MASK;
            if (sequence == 0) {
                now = waitUntilAtLeast(lastMillis + 1);
            }
        } else {
            sequence = 0;
        }
        lastMillis = now;

        return ((now - EPOCH_MILLIS) << (WORKER_BITS + SEQUENCE_BITS))
                | (workerId << SEQUENCE_BITS)
                | sequence;
    }

    /**
     * Decodes an ID into its parts (diagnostics and tests).
     */
    public static IdParts decode(long id) {
        long millis = (id >>> (WORKER_BITS + SEQUENCE_BITS)) + EPOCH_MILLIS;
        int workerId = (int) ((id >>> SEQUENCE_BITS) & MAX_WORKER_ID);
        int seq = (int) (id & SEQUENCE_MASK);
        return new IdParts(Instant.ofEpochMilli(millis), workerId, seq);
    }

    private long waitUntilAtLeast(long targetMillis) {
        long now = currentMillis.getAsLong();
        while (now < targetMillis) {
            Thread.onSpinWait();
            now = currentMillis.getAsLong();
        }
        return now;
    }

    private static void sleep(long millis) {
        try {
            TimeUnit.MILLISECONDS.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for clock", ex);
        }
    }

    public record IdParts(Instant timestamp, int workerId, int sequence) {
    }
}
