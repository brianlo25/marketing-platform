package com.example.marketing.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.lock.RedissonJobLock;
import com.example.marketing.common.test.Containers;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

/**
 * Admin idempotency and the Redisson job lock against a real Redis.
 */
class RedisSupportIT {

    private static final GenericContainer<?> REDIS = Containers.redis();
    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redis;
    private static RedissonClient redisson;

    @BeforeAll
    static void start() {
        REDIS.start();
        connectionFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        Config config = new Config();
        config.useSingleServer().setAddress("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        redisson = Redisson.create(config);
    }

    @AfterAll
    static void stop() {
        redisson.shutdown();
        connectionFactory.destroy();
        REDIS.stop();
    }

    @Test
    void sameKeyReturnsFirstResultAndRunsOnce() {
        AdminIdempotency idempotency = new AdminIdempotency(redis, new ObjectMapper(), "campaign");
        AtomicInteger runs = new AtomicInteger();

        Result first = idempotency.execute("alice", "key-00000001", Result.class,
                () -> new Result("created-" + runs.incrementAndGet()));
        Result second = idempotency.execute("alice", "key-00000001", Result.class,
                () -> new Result("created-" + runs.incrementAndGet()));

        assertThat(first).isEqualTo(second).isEqualTo(new Result("created-1"));
        assertThat(runs).hasValue(1);
        assertThat(redis.getExpire("mkt:campaign:idem-admin:alice:key-00000001", TimeUnit.HOURS))
                .isBetween(23L, 24L);
    }

    @Test
    void keysAreScopedPerAdmin() {
        AdminIdempotency idempotency = new AdminIdempotency(redis, new ObjectMapper(), "campaign");

        Result alice = idempotency.execute("alice", "key-00000002", Result.class, () -> new Result("a"));
        Result bob = idempotency.execute("bob", "key-00000002", Result.class, () -> new Result("b"));

        assertThat(alice.value()).isEqualTo("a");
        assertThat(bob.value()).isEqualTo("b");
    }

    @Test
    void failureReleasesKeySoTheClientCanRetry() {
        AdminIdempotency idempotency = new AdminIdempotency(redis, new ObjectMapper(), "campaign");

        assertThatThrownBy(() -> idempotency.execute("alice", "key-00000003", Result.class, () -> {
            throw new IllegalStateException("db down");
        })).isInstanceOf(IllegalStateException.class);

        Result retried = idempotency.execute("alice", "key-00000003", Result.class, () -> new Result("ok"));
        assertThat(retried.value()).isEqualTo("ok");
    }

    @Test
    void inFlightRequestIsRejected() {
        AdminIdempotency idempotency = new AdminIdempotency(redis, new ObjectMapper(), "campaign");
        redis.opsForValue().set("mkt:campaign:idem-admin:alice:key-00000004", AdminIdempotency.PROCESSING);

        assertThatThrownBy(() -> idempotency.execute("alice", "key-00000004", Result.class, () -> new Result("x")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode())
                        .isEqualTo(CommonErrorCode.IDEMPOTENT_REQUEST_PROCESSING));
    }

    @Test
    void invalidKeyIsRejected() {
        AdminIdempotency idempotency = new AdminIdempotency(redis, new ObjectMapper(), "campaign");

        assertThatThrownBy(() -> idempotency.execute("alice", "short", Result.class, () -> new Result("x")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode())
                        .isEqualTo(CommonErrorCode.IDEMPOTENCY_KEY_INVALID));
    }

    @Test
    void jobLockAllowsOnlyOneConcurrentRunner() throws Exception {
        RedissonJobLock lock = new RedissonJobLock(redisson);
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> holder = executor.submit(() -> lock.runExclusive("mkt:test:lock:job", () -> {
                runs.incrementAndGet();
                inside.countDown();
                await(release);
            }));
            assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();

            Future<Boolean> contender = executor.submit(() -> lock.runExclusive("mkt:test:lock:job",
                    runs::incrementAndGet));
            assertThat(contender.get(10, TimeUnit.SECONDS)).isFalse();

            release.countDown();
            assertThat(holder.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(lock.runExclusive("mkt:test:lock:job", runs::incrementAndGet)).isTrue();
            assertThat(runs).hasValue(2);
        } finally {
            executor.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    record Result(String value) {
    }
}
