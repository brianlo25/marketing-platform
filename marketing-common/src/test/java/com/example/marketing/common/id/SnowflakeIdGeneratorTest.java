package com.example.marketing.common.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SnowflakeIdGeneratorTest {

    private static final long T0 = SnowflakeIdGenerator.EPOCH_MILLIS + 1_000_000L;

    @Test
    void encodesTimestampWorkerAndSequence() {
        AtomicLong clock = new AtomicLong(T0);
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(new FixedWorkerIdProvider(37), clock::get);

        long first = generator.nextId();
        long second = generator.nextId();

        SnowflakeIdGenerator.IdParts parts = SnowflakeIdGenerator.decode(first);
        assertThat(parts.timestamp()).isEqualTo(Instant.ofEpochMilli(T0));
        assertThat(parts.workerId()).isEqualTo(37);
        assertThat(parts.sequence()).isZero();
        assertThat(SnowflakeIdGenerator.decode(second).sequence()).isEqualTo(1);
        assertThat(first).isPositive();
    }

    @Test
    void resetsSequenceWhenMillisecondAdvances() {
        AtomicLong clock = new AtomicLong(T0);
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(new FixedWorkerIdProvider(1), clock::get);
        generator.nextId();
        generator.nextId();

        clock.incrementAndGet();
        long id = generator.nextId();

        assertThat(SnowflakeIdGenerator.decode(id).sequence()).isZero();
        assertThat(SnowflakeIdGenerator.decode(id).timestamp()).isEqualTo(Instant.ofEpochMilli(T0 + 1));
    }

    @Test
    void waitsForNextMillisecondWhenSequenceIsExhausted() {
        AtomicLong clock = new AtomicLong(T0);
        AtomicLong reads = new AtomicLong();
        // Clock is frozen until the generator has spun a few times, then advances.
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(new FixedWorkerIdProvider(1), () -> {
            if (reads.incrementAndGet() > 4096 + 10) {
                return T0 + 1;
            }
            return clock.get();
        });

        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 4097; i++) {
            ids.add(generator.nextId());
        }

        SnowflakeIdGenerator.IdParts last = SnowflakeIdGenerator.decode(ids.get(4096));
        assertThat(last.timestamp()).isEqualTo(Instant.ofEpochMilli(T0 + 1));
        assertThat(last.sequence()).isZero();
        assertThat(Set.copyOf(ids)).hasSize(4097);
        assertThat(ids).isSorted();
    }

    @Test
    void toleratesSmallClockRegression() {
        AtomicLong clock = new AtomicLong(T0 + 10);
        AtomicLong calls = new AtomicLong();
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(new FixedWorkerIdProvider(1), () -> {
            // after the regression is detected the clock catches up again
            return calls.incrementAndGet() > 3 ? T0 + 10 : clock.get();
        });
        long first = generator.nextId();

        clock.set(T0 + 7);
        long second = generator.nextId();

        assertThat(second).isGreaterThan(first);
    }

    @Test
    void refusesLargeClockRegression() {
        AtomicLong clock = new AtomicLong(T0 + 100);
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(new FixedWorkerIdProvider(1), clock::get);
        generator.nextId();

        clock.set(T0 + 100 - SnowflakeIdGenerator.MAX_BACKWARD_MILLIS - 1);

        assertThatThrownBy(generator::nextId)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Clock moved backwards");
    }

    @Test
    void propagatesLostWorkerLease() {
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(() -> {
            throw new IllegalStateException("lease lost");
        });

        assertThatThrownBy(generator::nextId).hasMessage("lease lost");
    }

    @Test
    void generatesUniqueIdsUnderConcurrency() throws Exception {
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(new FixedWorkerIdProvider(5));
        int threads = 16;
        int perThread = 20_000;
        Set<Long> ids = ConcurrentHashMap.newKeySet();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        ids.add(generator.nextId());
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(ids).hasSize(threads * perThread);
    }

    @Test
    void rejectsOutOfRangeFixedWorkerId() {
        assertThatThrownBy(() -> new FixedWorkerIdProvider(1024)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FixedWorkerIdProvider(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
