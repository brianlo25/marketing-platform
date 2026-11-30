package com.example.marketing.common.id;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.OptionalInt;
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
 * ours (or whose record is gone) is renewed and generation resumes. When another instance holds our worker ID,
 * the old ID is dropped at once and a free one is leased instead; while none is free, generation stays disabled
 * and every renewal tries again.
 *
 * <p>The worker ID, the last renewal and whether the lease is held are published together as one immutable
 * {@link State}, so a reader never combines a new worker ID with an old validity or the reverse.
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

    /** {@code null} until started. */
    private volatile State state;
    private ScheduledExecutorService renewer;
    private volatile boolean running;

    /**
     * @param workerId  the leased worker ID, or the last one while {@code held} is false
     * @param renewedAt last successful acquisition or renewal
     * @param held      {@code false} once another instance holds the worker ID and no other one could be leased
     */
    private record State(int workerId, Instant renewedAt, boolean held) {
    }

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
     * Acquires a lease and starts renewing it.
     */
    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        int acquired = leaseAny().orElseThrow(() ->
                new IllegalStateException("No free Snowflake worker id for service " + service));
        state = new State(acquired, clock.instant(), true);
        startRenewer();
        running = true;
        log.info("Acquired Snowflake worker id {} for service {} (owner {})", acquired, service, owner);
    }

    @Override
    public int workerId() {
        State current = state;
        if (current == null) {
            throw new IllegalStateException("Worker id lease not acquired");
        }
        if (!isValid(current)) {
            throw new IllegalStateException("Worker id lease " + current.workerId() + " lost or stale for service "
                    + service);
        }
        return current.workerId();
    }

    /**
     * @return {@code true} while started, a lease is held and it was renewed within {@code maxStaleness}
     */
    public boolean isLeaseValid() {
        State current = state;
        return current != null && isValid(current);
    }

    private boolean isValid(State current) {
        return running && current.held()
                && Duration.between(current.renewedAt(), clock.instant()).compareTo(maxStaleness) <= 0;
    }

    /**
     * Renews the lease once; scheduled every {@code renewInterval}. Visible for tests.
     *
     * <p>Resuming after an outage is safe: while the renewal was failing the instance refused IDs after
     * {@code maxStaleness}, and a lease held by another instance is never taken. Switching to another worker ID
     * is safe too: the old one is never used again, and the new one is leased with the same atomic statements as
     * at start-up (ADR-0012).
     */
    synchronized void renew() {
        State current = state;
        if (!running || current == null) {
            return;
        }
        try {
            if (!current.held()) {
                switchWorkerId(current.workerId());
                return;
            }
            switch (store.renew(current.workerId(), owner, leaseTtl)) {
                case RENEWED -> state = new State(current.workerId(), clock.instant(), true);
                case RECLAIMED -> {
                    boolean wasStale = !isValid(current);
                    state = new State(current.workerId(), clock.instant(), true);
                    log.warn("Worker id lease {} for service {} was gone; reclaimed it{}", current.workerId(),
                            service, wasStale ? ", id generation resumes" : "");
                }
                case TAKEN -> {
                    // stop using the old worker id before anything else
                    state = new State(current.workerId(), current.renewedAt(), false);
                    log.warn("Worker id {} for service {} is now held by another instance; leasing another one",
                            current.workerId(), service);
                    switchWorkerId(current.workerId());
                }
                default -> throw new IllegalStateException("Unknown renewal");
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to renew worker id lease {} for service {}", current.workerId(), service, ex);
        }
    }

    /** Leases another worker ID; while none is free, generation stays disabled and the next renewal tries again. */
    private void switchWorkerId(int previous) {
        OptionalInt next = leaseAny();
        if (next.isPresent()) {
            state = new State(next.getAsInt(), clock.instant(), true);
            log.warn("Snowflake worker id for service {} switched from {} to {}; id generation resumes", service,
                    previous, next.getAsInt());
        } else {
            log.error("No free Snowflake worker id for service {}; id generation disabled until one is free",
                    service);
        }
    }

    /** Tries the worker IDs from a random starting point; the store makes each attempt atomic. */
    private OptionalInt leaseAny() {
        int slots = SnowflakeIdGenerator.MAX_WORKER_ID + 1;
        int startAt = ThreadLocalRandom.current().nextInt(slots);
        for (int i = 0; i < slots; i++) {
            int candidate = (startAt + i) % slots;
            if (store.acquire(candidate, owner, leaseTtl)) {
                return OptionalInt.of(candidate);
            }
        }
        return OptionalInt.empty();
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
     * Stops renewing and releases the lease if one is held. Idempotent.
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
        State current = state;
        if (current != null && current.held()) {
            try {
                // deletes only a row we own: a worker id another instance took is left alone
                store.release(current.workerId(), owner);
            } catch (RuntimeException ex) {
                log.warn("Failed to release worker id lease {}; it expires in {}", current.workerId(), leaseTtl, ex);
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
