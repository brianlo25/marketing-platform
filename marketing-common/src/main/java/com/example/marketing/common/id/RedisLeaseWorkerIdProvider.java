package com.example.marketing.common.id;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Acquires a worker ID by leasing {@code mkt:common:worker:{service}:{id}} in Redis and renews the lease
 * periodically (ADR-0004). When the lease cannot be renewed for longer than {@code maxStaleness}, ID
 * generation is refused so that two instances never use the same worker ID. When Redis is reachable again, a
 * lease key that has meanwhile expired is taken back and generation resumes; a key held by another instance
 * disables generation for good.
 *
 * <p>The lease is acquired in {@link SmartLifecycle#start()}, i.e. after all singletons are created, not during
 * bean creation: Lettuce's command-latency metrics resolve tracing beans lazily on the netty thread, which
 * deadlocks against the singleton lock if Redis is called while the context is still creating beans. Because of
 * the early {@link #PHASE}, the lease is held before the web server and MQ consumers start and released after
 * they stop. IDs must therefore not be generated in bean initialisation callbacks.
 */
public class RedisLeaseWorkerIdProvider implements WorkerIdProvider, SmartLifecycle, AutoCloseable {

    /**
     * Starts before the web server and message listeners, stops after them.
     */
    public static final int PHASE = Integer.MIN_VALUE + 1000;

    private static final Logger log = LoggerFactory.getLogger(RedisLeaseWorkerIdProvider.class);

    /** The lease is ours and was extended. */
    static final long RENEWED = 1;
    /** The key was gone (expired during an outage, or lost by Redis) and was taken back. */
    static final long RECLAIMED = 2;
    /** Another instance holds the key. */
    static final long TAKEN = 0;

    /*
     * Ours → extend. Gone → take it back with SET NX in the same script, so another instance cannot take it in
     * between: if one did, the key exists and this returns TAKEN.
     */
    private static final RedisScript<Long> RENEW = new DefaultRedisScript<>("""
            local holder = redis.call('GET', KEYS[1])
            if holder == ARGV[1] then
              redis.call('PEXPIRE', KEYS[1], ARGV[2])
              return 1
            end
            if not holder then
              redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2], 'NX')
              return 2
            end
            return 0
            """, Long.class);

    private static final RedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final String service;
    private final String owner;
    private final Duration leaseTtl;
    private final Duration renewInterval;
    private final Duration maxStaleness;
    private final Clock clock;

    private volatile int workerId = -1;
    private volatile Instant lastRenewedAt;
    private volatile boolean lost;
    private ScheduledExecutorService renewer;
    private volatile boolean running;

    public RedisLeaseWorkerIdProvider(StringRedisTemplate redis, String service, String owner,
                                      Duration leaseTtl, Duration renewInterval, Duration maxStaleness, Clock clock) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.service = Objects.requireNonNull(service, "service");
        this.owner = Objects.requireNonNull(owner, "owner");
        this.leaseTtl = Objects.requireNonNull(leaseTtl, "leaseTtl");
        this.renewInterval = Objects.requireNonNull(renewInterval, "renewInterval");
        this.maxStaleness = Objects.requireNonNull(maxStaleness, "maxStaleness");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (!maxStaleness.minus(leaseTtl).isNegative()) {
            throw new IllegalArgumentException("maxStaleness must be shorter than leaseTtl");
        }
    }

    /**
     * Acquires a lease and starts renewing it.
     */
    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        int slots = SnowflakeIdGenerator.MAX_WORKER_ID + 1;
        int startAt = ThreadLocalRandom.current().nextInt(slots);
        for (int i = 0; i < slots; i++) {
            int candidate = (startAt + i) % slots;
            Boolean acquired = redis.opsForValue()
                    .setIfAbsent(CommonRedisKeys.workerLease(service, candidate), owner, leaseTtl);
            if (Boolean.TRUE.equals(acquired)) {
                workerId = candidate;
                lastRenewedAt = clock.instant();
                startRenewer();
                running = true;
                log.info("Acquired Snowflake worker id {} for service {} (owner {})", candidate, service, owner);
                return;
            }
        }
        throw new IllegalStateException("No free Snowflake worker id for service " + service);
    }

    @Override
    public int workerId() {
        int id = workerId;
        if (id < 0) {
            throw new IllegalStateException("Worker id lease not acquired");
        }
        if (!isLeaseValid()) {
            throw new IllegalStateException("Worker id lease " + id + " lost or stale for service " + service);
        }
        return id;
    }

    /**
     * @return {@code true} while started, the lease is ours and it was renewed within {@code maxStaleness}
     */
    public boolean isLeaseValid() {
        Instant renewedAt = lastRenewedAt;
        return running && !lost && renewedAt != null
                && Duration.between(renewedAt, clock.instant()).compareTo(maxStaleness) <= 0;
    }

    /**
     * Renews the lease once; scheduled every {@code renewInterval}. Visible for tests.
     *
     * <p>A key that is gone is taken back (ADR-0004, implementation notes): after a Redis outage longer than the
     * lease TTL the key has expired, and without this every instance would stop generating IDs until restarted.
     * Taking it back is safe: while the renewal was failing the instance refused IDs after {@code maxStaleness},
     * and a key held by another instance is never taken.
     */
    void renew() {
        if (!running || lost) {
            return;
        }
        try {
            Long result = redis.execute(RENEW, List.of(CommonRedisKeys.workerLease(service, workerId)),
                    owner, String.valueOf(leaseTtl.toMillis()));
            if (result != null && result == RENEWED) {
                lastRenewedAt = clock.instant();
            } else if (result != null && result == RECLAIMED) {
                boolean wasStale = !isLeaseValid();
                lastRenewedAt = clock.instant();
                log.warn("Worker id lease {} for service {} was gone (expired during an outage or lost by Redis); "
                        + "reclaimed it{}", workerId, service, wasStale ? ", id generation resumes" : "");
            } else {
                lost = true;
                log.error("Worker id lease {} for service {} is owned by another instance; id generation disabled",
                        workerId, service);
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to renew worker id lease {} for service {}", workerId, service, ex);
        }
    }

    @Override
    public void stop() {
        close();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }

    /**
     * Stops renewing and releases the lease if it is still ours. Idempotent.
     */
    @Override
    public synchronized void close() {
        if (!running) {
            return;
        }
        running = false;
        if (renewer != null) {
            renewer.shutdownNow();
        }
        if (!lost) {
            try {
                redis.execute(RELEASE, List.of(CommonRedisKeys.workerLease(service, workerId)), owner);
            } catch (RuntimeException ex) {
                log.warn("Failed to release worker id lease {}; it expires in {}", workerId, leaseTtl, ex);
            }
        }
    }

    public String owner() {
        return owner;
    }

    private void startRenewer() {
        renewer = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "worker-id-lease-" + service);
            thread.setDaemon(true);
            return thread;
        });
        long interval = renewInterval.toMillis();
        renewer.scheduleWithFixedDelay(this::renew, interval, interval, TimeUnit.MILLISECONDS);
    }
}
