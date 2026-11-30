package com.example.marketing.common.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.common.test.Containers;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

class RedisLeaseWorkerIdProviderIT {

    private static final GenericContainer<?> REDIS = Containers.redis();
    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redis;

    private final List<RedisLeaseWorkerIdProvider> providers = new ArrayList<>();

    @BeforeAll
    static void startRedis() {
        REDIS.start();
        connectionFactory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
    }

    @AfterAll
    static void stopRedis() {
        connectionFactory.destroy();
        REDIS.stop();
    }

    @AfterEach
    void cleanUp() {
        providers.forEach(RedisLeaseWorkerIdProvider::close);
        redis.getRequiredConnectionFactory().getConnection().serverCommands().flushAll();
    }

    @Test
    void instancesOfTheSameServiceGetDistinctWorkerIds() {
        Set<Integer> ids = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            ids.add(provider("svc-a", "owner-" + i, Clock.systemUTC()).workerId());
        }

        assertThat(ids).hasSize(20);
    }

    @Test
    void leaseKeyHasTtlAndIsReleasedOnClose() {
        RedisLeaseWorkerIdProvider provider = provider("svc-b", "owner-1", Clock.systemUTC());
        String key = CommonRedisKeys.workerLease("svc-b", provider.workerId());

        assertThat(redis.opsForValue().get(key)).isEqualTo("owner-1");
        assertThat(redis.getExpire(key)).isBetween(1L, 60L);

        provider.close();
        providers.remove(provider);
        assertThat(redis.hasKey(key)).isFalse();
    }

    @Test
    void refusesIdsBeforeStartAndAfterStop() {
        RedisLeaseWorkerIdProvider provider = new RedisLeaseWorkerIdProvider(redis, "svc-e", "owner-1",
                Duration.ofSeconds(60), Duration.ofHours(1), Duration.ofSeconds(40), Clock.systemUTC());
        assertThat(provider.isRunning()).isFalse();
        assertThatThrownBy(provider::workerId).hasMessageContaining("not acquired");

        provider.start();
        assertThat(provider.isRunning()).isTrue();
        assertThat(provider.workerId()).isBetween(0, SnowflakeIdGenerator.MAX_WORKER_ID);

        provider.stop();
        assertThat(provider.isRunning()).isFalse();
        assertThatThrownBy(provider::workerId).isInstanceOf(IllegalStateException.class);
        provider.close(); // idempotent
    }

    @Test
    void stopsGeneratingWhenLeaseIsTakenByAnotherInstance() {
        RedisLeaseWorkerIdProvider provider = provider("svc-c", "owner-1", Clock.systemUTC());
        String key = CommonRedisKeys.workerLease("svc-c", provider.workerId());

        redis.opsForValue().set(key, "someone-else");
        provider.renew();

        assertThat(provider.isLeaseValid()).isFalse();
        assertThatThrownBy(provider::workerId).isInstanceOf(IllegalStateException.class);
        // the foreign lease must not be deleted on close
        provider.close();
        assertThat(redis.opsForValue().get(key)).isEqualTo("someone-else");
    }

    @Test
    void becomesInvalidWhenRenewalIsStale() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-27T00:00:00Z"));
        RedisLeaseWorkerIdProvider provider = provider("svc-d", "owner-1", clock);
        assertThat(provider.isLeaseValid()).isTrue();

        clock.advance(Duration.ofSeconds(41));
        assertThat(provider.isLeaseValid()).isFalse();

        provider.renew();
        assertThat(provider.isLeaseValid()).isTrue();
    }

    @Test
    void reclaimsTheLeaseWhenRedisLostTheKey() {
        RedisLeaseWorkerIdProvider provider = provider("svc-f", "owner-1", Clock.systemUTC());
        int workerId = provider.workerId();
        String key = CommonRedisKeys.workerLease("svc-f", workerId);

        // e.g. Redis restarted without the key, or a failover to a replica that had not received it
        redis.delete(key);
        provider.renew();

        assertThat(redis.opsForValue().get(key)).isEqualTo("owner-1");
        assertThat(redis.getExpire(key)).as("taken back with the lease TTL").isBetween(1L, 60L);
        assertThat(provider.isLeaseValid()).isTrue();
        assertThat(provider.workerId()).isEqualTo(workerId);
    }

    @Test
    void resumesAfterAnOutageLongerThanTheLease() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-30T00:00:00Z"));
        RedisLeaseWorkerIdProvider provider = provider("svc-g", "owner-1", clock);
        int workerId = provider.workerId();
        String key = CommonRedisKeys.workerLease("svc-g", workerId);

        // Redis unreachable for 70 s: no renewal, so generation stops after 40 s and the key expires at 60 s
        clock.advance(Duration.ofSeconds(70));
        redis.delete(key);
        assertThat(provider.isLeaseValid()).isFalse();
        assertThatThrownBy(provider::workerId).isInstanceOf(IllegalStateException.class);

        // Redis is back: the next renewal takes the expired key back and generation resumes
        provider.renew();
        assertThat(provider.isLeaseValid()).isTrue();
        assertThat(provider.workerId()).isEqualTo(workerId);
        assertThat(redis.opsForValue().get(key)).isEqualTo("owner-1");
    }

    @Test
    void neverTakesAKeyThatAnotherInstanceAcquiredMeanwhile() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-30T00:00:00Z"));
        RedisLeaseWorkerIdProvider provider = provider("svc-h", "owner-1", clock);
        String key = CommonRedisKeys.workerLease("svc-h", provider.workerId());

        // the key expired during an outage and a newly started instance took the free worker id first
        clock.advance(Duration.ofSeconds(70));
        redis.delete(key);
        redis.opsForValue().set(key, "owner-2", Duration.ofSeconds(60));
        provider.renew();

        assertThat(provider.isLeaseValid()).isFalse();
        assertThat(redis.opsForValue().get(key)).isEqualTo("owner-2");
        provider.close();
        assertThat(redis.opsForValue().get(key)).as("the other instance keeps its lease").isEqualTo("owner-2");
    }

    private RedisLeaseWorkerIdProvider provider(String service, String owner, Clock clock) {
        RedisLeaseWorkerIdProvider provider = new RedisLeaseWorkerIdProvider(redis, service, owner,
                Duration.ofSeconds(60), Duration.ofHours(1), Duration.ofSeconds(40), clock);
        provider.start();
        providers.add(provider);
        return provider;
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
