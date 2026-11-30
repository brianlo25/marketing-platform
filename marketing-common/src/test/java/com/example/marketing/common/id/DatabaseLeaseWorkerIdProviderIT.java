package com.example.marketing.common.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.common.test.Containers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;

/**
 * Worker ID leases in MySQL (ADR-0012): the provider's lease life cycle and the store's guarantees, against the
 * real migration and the real mapper SQL.
 */
class DatabaseLeaseWorkerIdProviderIT {

    private static final MySQLContainer<?> MYSQL = Containers.mysql("mkt_common");
    /** The table comes from the services' migration, so the test checks the DDL that is actually deployed. */
    private static final List<Path> MIGRATIONS = List.of(
            Path.of("..", "campaign-service", "src/main/resources/db/migration/V5__create_id_worker_lease.sql"),
            Path.of("..", "audience-service", "src/main/resources/db/migration/V5__create_id_worker_lease.sql"),
            Path.of("..", "reach-service", "src/main/resources/db/migration/V5__create_id_worker_lease.sql"));

    private static JdbcTemplate jdbc;
    private static WorkerLeaseStore store;

    private final List<LeaseWorkerIdProvider> providers = new ArrayList<>();

    @BeforeAll
    static void startMySql() throws Exception {
        MYSQL.start();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(),
                MYSQL.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute(Files.readString(MIGRATIONS.get(0)));

        SqlSessionFactoryBean factory = new SqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setMapperLocations(new PathMatchingResourcePatternResolver()
                .getResources("classpath*:mapper/common/WorkerLeaseMapper.xml"));
        store = new MyBatisWorkerLeaseStore(new SqlSessionTemplate(factory.getObject())
                .getMapper(WorkerLeaseMapper.class));
    }

    @AfterAll
    static void stopMySql() {
        MYSQL.stop();
    }

    @AfterEach
    void cleanUp() {
        providers.forEach(LeaseWorkerIdProvider::close);
        jdbc.update("DELETE FROM id_worker_lease");
    }

    @Test
    void everyServiceCreatesTheSameTable() throws Exception {
        String campaign = Files.readString(MIGRATIONS.get(0));
        for (Path migration : MIGRATIONS) {
            assertThat(Files.readString(migration)).as(migration.toString()).isEqualTo(campaign);
        }
    }

    @Test
    void instancesGetDistinctWorkerIds() {
        Set<Integer> ids = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            ids.add(provider("owner-" + i, Clock.systemUTC()).workerId());
        }

        assertThat(ids).hasSize(20);
    }

    @Test
    void leaseExpiresByTheDatabaseClockAndIsReleasedOnClose() {
        LeaseWorkerIdProvider provider = provider("owner-1", Clock.systemUTC());
        int workerId = provider.workerId();

        assertThat(owner(workerId)).isEqualTo("owner-1");
        Long secondsLeft = jdbc.queryForObject("SELECT TIMESTAMPDIFF(SECOND, UTC_TIMESTAMP(3), expires_at) "
                + "FROM id_worker_lease WHERE worker_id = ?", Long.class, workerId);
        assertThat(secondsLeft).isBetween(50L, 60L);

        provider.close();
        providers.remove(provider);
        assertThat(owner(workerId)).isNull();
    }

    @Test
    void refusesIdsBeforeStartAndAfterStop() {
        LeaseWorkerIdProvider provider = new LeaseWorkerIdProvider(store, "svc", "owner-1", Duration.ofSeconds(60),
                Duration.ofHours(1), Duration.ofSeconds(40), Clock.systemUTC());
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
    void aLiveLeaseIsNeverTakenOver() {
        int workerId = provider("owner-1", Clock.systemUTC()).workerId();

        assertThat(store.acquire(workerId, "owner-2", Duration.ofSeconds(60))).isFalse();
        assertThat(owner(workerId)).isEqualTo("owner-1");
    }

    @Test
    void aCrashedInstancesWorkerIdIsReusedOnlyAfterItsLeaseExpires() {
        // owner-1 crashed without releasing: its row stays until the lease expires
        assertThat(store.acquire(500, "owner-1", Duration.ofSeconds(60))).isTrue();
        assertThat(store.acquire(500, "owner-2", Duration.ofSeconds(60))).isFalse();

        expire(500);
        assertThat(store.acquire(500, "owner-2", Duration.ofSeconds(60))).isTrue();
        assertThat(owner(500)).isEqualTo("owner-2");
    }

    @Test
    void onlyOneOfManyConcurrentInstancesGetsTheSameWorkerId() throws Exception {
        int instances = 8;
        ExecutorService pool = Executors.newFixedThreadPool(instances);
        List<Future<Boolean>> results = new ArrayList<>();
        try {
            for (int round = 0; round < 10; round++) {
                int workerId = 600 + round;
                CountDownLatch go = new CountDownLatch(1);
                results.clear();
                for (int i = 0; i < instances; i++) {
                    String owner = "owner-" + i;
                    Callable<Boolean> attempt = () -> {
                        go.await();
                        return store.acquire(workerId, owner, Duration.ofSeconds(60));
                    };
                    results.add(pool.submit(attempt));
                }
                go.countDown();
                int winners = 0;
                for (Future<Boolean> result : results) {
                    winners += result.get() ? 1 : 0;
                }
                assertThat(winners).as("worker id %d", workerId).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void switchesToAnotherWorkerIdWhenItsLeaseIsTaken() {
        LeaseWorkerIdProvider provider = provider("owner-1", Clock.systemUTC());
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(provider);
        int workerId = provider.workerId();

        jdbc.update("UPDATE id_worker_lease SET owner = 'someone-else' WHERE worker_id = ?", workerId);
        provider.renew();

        int switched = provider.workerId();
        assertThat(switched).as("the taken worker id is never used again").isNotEqualTo(workerId);
        assertThat(provider.isLeaseValid()).isTrue();
        assertThat(owner(switched)).isEqualTo("owner-1");
        assertThat(SnowflakeIdGenerator.decode(generator.nextId()).workerId()).isEqualTo(switched);
        // the other instance keeps its lease, also when this one shuts down
        assertThat(owner(workerId)).isEqualTo("someone-else");
        provider.close();
        assertThat(owner(workerId)).isEqualTo("someone-else");
        assertThat(owner(switched)).as("the new lease is released").isNull();
    }

    @Test
    void staysDisabledWhileNoWorkerIdIsFreeAndResumesWhenOneIs() {
        LeaseWorkerIdProvider provider = provider("owner-1", Clock.systemUTC());
        int workerId = provider.workerId();
        // every other worker id is held by live instances, and ours is taken
        List<Object[]> others = new ArrayList<>();
        for (int id = 0; id <= SnowflakeIdGenerator.MAX_WORKER_ID; id++) {
            if (id != workerId) {
                others.add(new Object[]{id, "other-" + id});
            }
        }
        jdbc.batchUpdate("INSERT INTO id_worker_lease (worker_id, owner, expires_at, created_at, updated_at) "
                + "VALUES (?, ?, TIMESTAMPADD(MINUTE, 10, UTC_TIMESTAMP(3)), UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))",
                others);
        jdbc.update("UPDATE id_worker_lease SET owner = 'someone-else', "
                + "expires_at = TIMESTAMPADD(MINUTE, 10, UTC_TIMESTAMP(3)) WHERE worker_id = ?", workerId);

        provider.renew();
        assertThat(provider.isLeaseValid()).isFalse();
        assertThatThrownBy(provider::workerId).isInstanceOf(IllegalStateException.class);

        // an instance shuts down and frees worker id 7: the next renewal leases it
        jdbc.update("DELETE FROM id_worker_lease WHERE worker_id = 7");
        provider.renew();
        assertThat(provider.isLeaseValid()).isTrue();
        assertThat(provider.workerId()).isEqualTo(7);
        assertThat(owner(7)).isEqualTo("owner-1");
    }

    @Test
    void becomesInvalidWhenRenewalIsStale() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-30T00:00:00Z"));
        LeaseWorkerIdProvider provider = provider("owner-1", clock);
        assertThat(provider.isLeaseValid()).isTrue();

        clock.advance(Duration.ofSeconds(41));
        assertThat(provider.isLeaseValid()).isFalse();

        provider.renew();
        assertThat(provider.isLeaseValid()).isTrue();
    }

    @Test
    void reclaimsTheLeaseWhenTheRowIsGone() {
        LeaseWorkerIdProvider provider = provider("owner-1", Clock.systemUTC());
        int workerId = provider.workerId();

        // e.g. a database restored from a backup taken before this instance started
        jdbc.update("DELETE FROM id_worker_lease WHERE worker_id = ?", workerId);
        provider.renew();

        assertThat(owner(workerId)).isEqualTo("owner-1");
        assertThat(provider.isLeaseValid()).isTrue();
        assertThat(provider.workerId()).isEqualTo(workerId);
    }

    @Test
    void resumesAfterAnOutageLongerThanTheLease() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-30T00:00:00Z"));
        LeaseWorkerIdProvider provider = provider("owner-1", clock);
        int workerId = provider.workerId();

        // database unreachable for 70 s: generation stops after 40 s and the lease expires at 60 s
        clock.advance(Duration.ofSeconds(70));
        expire(workerId);
        assertThat(provider.isLeaseValid()).isFalse();
        assertThatThrownBy(provider::workerId).isInstanceOf(IllegalStateException.class);

        // the database is back and nobody took the expired lease: the next renewal resumes generation
        provider.renew();
        assertThat(provider.isLeaseValid()).isTrue();
        assertThat(provider.workerId()).isEqualTo(workerId);
        assertThat(jdbc.queryForObject("SELECT expires_at > UTC_TIMESTAMP(3) FROM id_worker_lease "
                + "WHERE worker_id = ?", Boolean.class, workerId)).isTrue();
    }

    @Test
    void neverTakesBackALeaseAnotherInstanceTookOverAfterExpiry() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-30T00:00:00Z"));
        LeaseWorkerIdProvider provider = provider("owner-1", clock);
        int workerId = provider.workerId();

        // the lease expired during an outage and a newly started instance took the worker id
        clock.advance(Duration.ofSeconds(70));
        expire(workerId);
        assertThat(store.acquire(workerId, "owner-2", Duration.ofSeconds(60))).isTrue();
        provider.renew();

        // it moves to a free worker id instead of taking its old one back
        assertThat(provider.isLeaseValid()).isTrue();
        assertThat(provider.workerId()).isNotEqualTo(workerId);
        provider.close();
        assertThat(owner(workerId)).as("the other instance keeps its lease").isEqualTo("owner-2");
    }

    private LeaseWorkerIdProvider provider(String owner, Clock clock) {
        LeaseWorkerIdProvider provider = new LeaseWorkerIdProvider(store, "svc", owner, Duration.ofSeconds(60),
                Duration.ofHours(1), Duration.ofSeconds(40), clock);
        provider.start();
        providers.add(provider);
        return provider;
    }

    private static String owner(int workerId) {
        List<String> owners = jdbc.queryForList("SELECT owner FROM id_worker_lease WHERE worker_id = ?",
                String.class, workerId);
        return owners.isEmpty() ? null : owners.get(0);
    }

    /** Moves the lease into the past, as if its TTL had run out by the database clock. */
    private static void expire(int workerId) {
        jdbc.update("UPDATE id_worker_lease SET expires_at = TIMESTAMPADD(SECOND, -1, UTC_TIMESTAMP(3)) "
                + "WHERE worker_id = ?", workerId);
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
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
