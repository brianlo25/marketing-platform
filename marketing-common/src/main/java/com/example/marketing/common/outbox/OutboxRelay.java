package com.example.marketing.common.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Sends outbox records to RocketMQ (docs/design/04-mq.md section 6):
 * <ol>
 *   <li>right after the business transaction commits ({@link #sendAsync});</li>
 *   <li>by a periodic scan that picks up records the first path missed (crash, broker outage).</li>
 * </ol>
 * Every send first claims the record with a compare-and-set lease on {@code next_retry_at}, so replicas never send
 * the same record concurrently. No DB transaction is held while talking to the broker. Delivery is at-least-once.
 */
public class OutboxRelay implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int PENDING_GAUGE_EVERY_SCANS = 10;
    private static final int CLEANUP_EVERY_SCANS = 3600;
    private static final int CLEANUP_BATCH = 1000;

    private final OutboxMapper mapper;
    private final OutboxSender sender;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final OutboxProperties properties;
    private final AtomicLong pending = new AtomicLong();
    private final Counter sentCounter;
    private final Counter failedCounter;

    private volatile boolean running;
    private ScheduledExecutorService scanner;
    private ThreadPoolExecutor immediateSender;
    private long scans;

    public OutboxRelay(OutboxMapper mapper, OutboxSender sender, ObjectMapper objectMapper, Clock clock,
                       OutboxProperties properties, MeterRegistry meterRegistry) {
        this.mapper = mapper;
        this.sender = sender;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.properties = properties;
        if (meterRegistry != null) {
            Gauge.builder("mkt_outbox_pending", pending, AtomicLong::get)
                    .description("Outbox records waiting to be sent").register(meterRegistry);
            sentCounter = Counter.builder("mkt_outbox_send_total").tag("outcome", "sent").register(meterRegistry);
            failedCounter = Counter.builder("mkt_outbox_send_total").tag("outcome", "error").register(meterRegistry);
        } else {
            sentCounter = null;
            failedCounter = null;
        }
    }

    /**
     * Sends a just-committed record in the background. Skipped when the relay is stopped or its queue is full;
     * the scan then sends the record after {@code initialDelay}.
     */
    public void sendAsync(long id, Instant expectedNextRetryAt) {
        ThreadPoolExecutor executor = immediateSender;
        if (!running || executor == null) {
            return;
        }
        executor.execute(() -> {
            try {
                Instant leaseUntil = now().plus(properties.lease());
                if (mapper.claim(id, expectedNextRetryAt, leaseUntil) == 1) {
                    OutboxMessage message = mapper.findById(id);
                    if (message != null) {
                        deliver(message);
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Immediate outbox send failed for {}; the scan will retry", id, e);
            }
        });
    }

    /**
     * Claims and sends the records that are due. Public for tests and manual triggering.
     *
     * @return number of records this call claimed and attempted
     */
    public int scanOnce() {
        Instant now = now();
        List<OutboxMessage> due = mapper.findDue(now, properties.batchSize());
        int handled = 0;
        for (OutboxMessage message : due) {
            if (mapper.claim(message.getId(), message.getNextRetryAt(), now.plus(properties.lease())) == 1) {
                deliver(message);
                handled++;
            }
        }
        return handled;
    }

    private void deliver(OutboxMessage message) {
        try {
            OutboxPayload payload = objectMapper.readValue(message.getPayload(), OutboxPayload.class);
            sender.send(message, payload);
            mapper.markSent(message.getId(), now());
            increment(sentCounter);
        } catch (Exception e) {
            int attempts = message.getRetryCount() + 1;
            boolean exhausted = attempts >= properties.maxRetries();
            OutboxStatus status = exhausted ? OutboxStatus.FAILED : OutboxStatus.NEW;
            mapper.markFailedAttempt(message.getId(), attempts, now().plus(backoff(attempts)), status);
            increment(failedCounter);
            if (exhausted) {
                log.error("Outbox record {} (topic {}, key {}) FAILED after {} attempts", message.getId(),
                        message.getTopic(), message.getMsgKey(), attempts, e);
            } else {
                log.warn("Outbox record {} send attempt {} failed: {}", message.getId(), attempts, e.toString());
            }
        }
    }

    /**
     * Exponential backoff: 1s, 2s, 4s, ... capped at {@code maxBackoff}.
     */
    Duration backoff(int attempts) {
        long seconds = 1L << Math.min(attempts - 1, 30);
        Duration delay = Duration.ofSeconds(seconds);
        return delay.compareTo(properties.maxBackoff()) > 0 ? properties.maxBackoff() : delay;
    }

    private void scanSafely() {
        try {
            scanOnce();
            scans++;
            if (scans % PENDING_GAUGE_EVERY_SCANS == 1) {
                pending.set(mapper.countByStatus(OutboxStatus.NEW));
            }
            if (scans % CLEANUP_EVERY_SCANS == 1) {
                purgeSent();
            }
        } catch (RuntimeException e) {
            log.warn("Outbox scan failed", e);
        }
    }

    /**
     * Deletes {@code SENT} records older than the retention period.
     */
    public int purgeSent() {
        Instant before = now().minus(properties.retention());
        int total = 0;
        int deleted;
        do {
            deleted = mapper.deleteSentBefore(before, CLEANUP_BATCH);
            total += deleted;
        } while (deleted == CLEANUP_BATCH && running);
        return total;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static void increment(Counter counter) {
        if (counter != null) {
            counter.increment();
        }
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        immediateSender = new ThreadPoolExecutor(1, 4, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1000),
                runnable -> daemon(runnable, "outbox-send"), new ThreadPoolExecutor.DiscardPolicy());
        scanner = Executors.newSingleThreadScheduledExecutor(runnable -> daemon(runnable, "outbox-scan"));
        long interval = properties.scanInterval().toMillis();
        scanner.scheduleWithFixedDelay(this::scanSafely, interval, interval, TimeUnit.MILLISECONDS);
        running = true;
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        scanner.shutdown();
        immediateSender.shutdown();
        try {
            if (!immediateSender.awaitTermination(5, TimeUnit.SECONDS)) {
                immediateSender.shutdownNow();
            }
            if (!scanner.awaitTermination(5, TimeUnit.SECONDS)) {
                scanner.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private static Thread daemon(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }
}
