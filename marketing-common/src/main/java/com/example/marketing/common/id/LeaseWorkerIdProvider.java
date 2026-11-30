package com.example.marketing.common.id;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Acquires a worker ID by leasing it in a {@link WorkerLeaseStore} and renews the lease periodically (ADR-0012).
 * When the lease cannot be renewed for longer than {@code maxStaleness}, ID generation is refused so that two
 * instances never use the same worker ID; {@code maxStaleness} is shorter than the lease TTL, so the instance
 * stops before anyone else can take its expired lease. When the store is reachable again, a lease that is still
 * ours (or whose record is gone) is renewed and generation resumes; a lease held by another instance disables
 * generation for good.
 *
 * <p>The lease is acquired in {@link SmartLifecycle#start()}, i.e. after all singletons are created, not during
 * bean creation: Lettuce's command-latency metrics resolve tracing beans lazily on the netty thread, which
 * deadlocks against the singleton lock if a remote call is made while the context is still creating beans
 * (found with the Redis store, ADR-0004). Because of the early {@link #PHASE}, the lease is held before the web
 * server and MQ consumers start and released after they stop. IDs must therefore not be generated in bean
 * initialisation callbacks.
 */
public class LeaseWorkerIdProvider implements WorkerIdProvider, SmartLifecycle, AutoCloseable {

    /**
     * Starts before the web server and message listeners, stops after them.
     */
    public static final int PHASE = Integer.MIN_VALUE + 1000;

    private static final Logger log = LoggerFactory.getLogger(LeaseWorkerIdProvider.class);

    private final WorkerLeaseStore store;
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

    public LeaseWorkerIdProvider(WorkerLeaseStore store, String service, String owner, Duration leaseTtl,
                                 Duration renewInterval, Duration maxStaleness, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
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
     * Acquires a lease, trying the worker IDs from a random starting point, and starts renewing it.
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
            if (store.acquire(candidate, owner, leaseTtl)) {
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
     * <p>Resuming after an outage is safe: while the renewal was failing the instance refused IDs after
     * {@code maxStaleness}, and a lease held by another instance is never taken (ADR-0012).
     */
    void renew() {
        if (!running || lost) {
            return;
        }
        try {
            WorkerLeaseStore.Renewal renewal = store.renew(workerId, owner, leaseTtl);
            switch (renewal) {
                case RENEWED -> lastRenewedAt = clock.instant();
                case RECLAIMED -> {
                    boolean wasStale = !isLeaseValid();
                    lastRenewedAt = clock.instant();
                    log.warn("Worker id lease {} for service {} was gone; reclaimed it{}", workerId, service,
                            wasStale ? ", id generation resumes" : "");
                }
                case TAKEN -> {
                    lost = true;
                    log.error("Worker id lease {} for service {} is owned by another instance; id generation "
                            + "disabled", workerId, service);
                }
                default -> throw new IllegalStateException("Unknown renewal " + renewal);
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
                store.release(workerId, owner);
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
