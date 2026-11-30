package com.example.marketing.audience;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.audience.application.SnapshotWorker;
import com.example.marketing.audience.support.Api;
import com.example.marketing.audience.support.Api.Response;
import com.example.marketing.audience.support.IntegrationTestBase;
import com.example.marketing.audience.support.TestUsers;
import com.example.marketing.audience.support.TestUsers.Profile;
import com.example.marketing.common.time.BusinessClock;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * STATIC snapshots (PRD AUD-007, 6.9.5; docs/design/01-architecture.md section 3.5): the members are exactly the
 * users the rule selects, they stay fixed when the rule changes, paging returns each member once, interrupted
 * computations are redone, and concurrent workers never compute one snapshot twice.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SnapshotIT extends IntegrationTestBase {

    static final int USERS = 20_000;
    private static final Logger log = LoggerFactory.getLogger(SnapshotIT.class);

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SnapshotWorker worker;
    @Autowired
    private com.example.marketing.audience.domain.snapshot.SnapshotRepository snapshotRepository;
    @Autowired
    private com.example.marketing.audience.domain.audience.AudienceRepository audienceRepository;
    @Autowired
    private com.example.marketing.audience.domain.rule.UserFactsLoader factsLoader;
    @Autowired
    private com.example.marketing.audience.application.RuleTrees ruleTrees;
    @Autowired
    private com.example.marketing.common.lock.JobLock jobLock;
    @Autowired
    private com.example.marketing.audience.domain.port.AudienceLockKeys lockKeys;
    @Autowired
    private io.micrometer.core.instrument.MeterRegistry meterRegistry;
    @Autowired
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    private Api api;
    private String targetCity;
    private String vipTag;
    private final Set<Long> expected = new HashSet<>();

    @BeforeAll
    void createUsers() {
        api = new Api(rest);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        targetCity = "目標市-" + suffix;
        String otherCity = "其他市-" + suffix;
        vipTag = "vip_" + suffix;
        Response tag = api.admin(HttpMethod.POST, "/api/v1/admin/tags", "ADMIN",
                Map.of("code", vipTag, "name", "VIP", "dataType", "BOOLEAN"));
        assertThat(tag.status()).as(tag.toString()).isEqualTo(200);

        long base = TestUsers.newRange();
        LocalDate today = BusinessClock.bizDate(Instant.now());
        String[] levels = {"NORMAL", "SILVER", "GOLD", "PLATINUM"};
        List<Profile> profiles = new ArrayList<>();
        List<Object[]> vipRows = new ArrayList<>();
        Timestamp now = Timestamp.from(Instant.now());
        for (int i = 0; i < USERS; i++) {
            long id = base + i;
            profiles.add(new Profile(id, levels[i % 4], i % 3 == 0 ? targetCity : otherCity, null,
                    Instant.now().minus(Duration.ofDays(100)), 0));
            if (i % 2 == 0) {
                vipRows.add(new Object[]{id, id, vipTag, now, now});
            }
            boolean cart = i % 5 == 0;
            boolean paid = i % 7 == 0;
            if (i % 4 >= 2 && i % 3 == 0 && cart && !paid && i % 2 == 0) {
                expected.add(id);
            }
        }
        TestUsers.insertProfiles(jdbc, profiles);
        for (int from = 0; from < vipRows.size(); from += 1000) {
            jdbc.batchUpdate("INSERT INTO user_tag_value (id, user_id, tag_code, value_bool, created_at, updated_at, "
                    + "version) VALUES (?, ?, ?, 1, ?, ?, 0)", vipRows.subList(from, Math.min(vipRows.size(), from + 1000)));
        }
        for (int i = 0; i < USERS; i++) {
            if (i % 5 == 0) {
                TestUsers.insertBehavior(jdbc, base + i, "CART_ADD", today.minusDays(2), 1, null);
            }
            if (i % 7 == 0) {
                TestUsers.insertBehavior(jdbc, base + i, "ORDER_PAID", today.minusDays(1), 1, "300.00");
            }
        }
        assertThat(expected).hasSizeGreaterThan(100);
        indexUsers(java.util.stream.LongStream.range(base, base + USERS).boxed().toList());
    }

    private Map<String, Object> rule() {
        return Map.of("type", "AND", "children", List.of(
                Map.of("type", "ATTRIBUTE", "tag", "member_level", "operator", "GTE", "value", "GOLD"),
                Map.of("type", "ATTRIBUTE", "tag", "city", "operator", "IN", "values", List.of(targetCity)),
                Map.of("type", "BEHAVIOR", "eventType", "CART_ADD", "windowDays", 30, "aggregation", "COUNT",
                        "operator", "GTE", "value", 1),
                Map.of("type", "BEHAVIOR", "eventType", "ORDER_PAID", "windowDays", 30, "aggregation", "COUNT",
                        "operator", "EQ", "value", 0),
                Map.of("type", "ATTRIBUTE", "tag", vipTag, "operator", "IS_TRUE")));
    }

    private String createStatic(Map<String, Object> ruleTree) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "snapshot-" + UUID.randomUUID());
        body.put("type", "STATIC");
        body.put("ruleTree", ruleTree);
        Response created = api.operator(HttpMethod.POST, "/api/v1/admin/audiences", body);
        assertThat(created.status()).as(created.toString()).isEqualTo(200);
        return created.id();
    }

    private String requestSnapshot(String audienceId) {
        Response snapshot = api.operator(HttpMethod.POST, "/api/v1/admin/audiences/" + audienceId + "/snapshots", null);
        assertThat(snapshot.status()).as(snapshot.toString()).isEqualTo(200);
        assertThat(snapshot.<String>read("$.data.status")).isEqualTo("PENDING");
        return snapshot.read("$.data.id");
    }

    private Response snapshot(String id) {
        return api.operator(HttpMethod.GET, "/api/v1/admin/snapshots/" + id, null);
    }

    private Set<Long> allMembers(String snapshotId) {
        Set<Long> members = new HashSet<>();
        String cursor = null;
        int pages = 0;
        do {
            Response page = api.operator(HttpMethod.GET, "/api/v1/admin/snapshots/" + snapshotId + "/members?size=1000"
                    + (cursor == null ? "" : "&cursor=" + cursor), null);
            List<String> items = page.read("$.data.items");
            items.forEach(id -> assertThat(members.add(Long.parseLong(id))).as("member listed twice: " + id).isTrue());
            cursor = page.read("$.data.nextCursor");
            pages++;
        } while (cursor != null);
        assertThat(pages).isGreaterThanOrEqualTo(1);
        return members;
    }

    @Test
    void snapshotContainsExactlyTheSelectedUsersAndStaysFixed() {
        String audienceId = createStatic(rule());
        String snapshotId = requestSnapshot(audienceId);
        assertThat(api.operator(HttpMethod.GET, "/api/v1/admin/snapshots/" + snapshotId + "/members", null).code())
                .as("not readable before COMPLETED").isEqualTo(20021);

        long started = System.nanoTime();
        assertThat(worker.runOnce()).isGreaterThanOrEqualTo(1);
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        int scanned = snapshot(snapshotId).<Integer>read("$.data.scannedUsers");
        log.info("Snapshot of {} users computed in {} ms", scanned, elapsedMs);

        Response done = snapshot(snapshotId);
        assertThat(done.<String>read("$.data.status")).isEqualTo("COMPLETED");
        assertThat(done.<Integer>read("$.data.totalCount")).isEqualTo(expected.size());
        // the rule translates exactly, so Elasticsearch narrows the evaluation to the matching users (ADR-0009)
        assertThat(done.<Integer>read("$.data.scannedUsers")).isGreaterThanOrEqualTo(expected.size())
                .isLessThan(USERS);
        assertThat(done.<String>read("$.data.expireAt")).isNotNull();
        assertThat(allMembers(snapshotId)).isEqualTo(expected);
        // PRD 7.1 local target is 100,000 users within 2 minutes
        assertThat(elapsedMs).isLessThan(60_000);

        // the estimate uses the same evaluator, so it agrees with the snapshot
        Response estimate = api.operator(HttpMethod.POST, "/api/v1/admin/audiences/estimate",
                Map.of("ruleTree", rule()));
        assertThat(estimate.<String>read("$.data.estimatedCount")).as("long is written as a string")
                .isEqualTo(Integer.toString(expected.size()));
        assertThat(estimate.<Boolean>read("$.data.exact")).isTrue();
        assertThat(estimate.<String>read("$.data.source")).isEqualTo("ES");

        Response detail = api.operator(HttpMethod.GET, "/api/v1/admin/audiences/" + audienceId, null);
        assertThat(detail.<String>read("$.data.audience.latestSnapshotId")).isEqualTo(snapshotId);

        // a new rule version does not change the existing snapshot (PRD US-13, US-14)
        Map<String, Object> goldOnly = Map.of("type", "AND", "children", List.of(
                Map.of("type", "ATTRIBUTE", "tag", "member_level", "operator", "EQ", "value", "GOLD"),
                Map.of("type", "ATTRIBUTE", "tag", "city", "operator", "EQ", "value", targetCity)));
        Response updated = api.operator(HttpMethod.PUT, "/api/v1/admin/audiences/" + audienceId,
                Map.of("name", "renamed", "ruleTree", goldOnly));
        assertThat(updated.<Integer>read("$.data.audience.currentVersion")).isEqualTo(2);
        String second = requestSnapshot(audienceId);
        worker.runOnce();
        assertThat(snapshot(second).<Integer>read("$.data.versionNo")).isEqualTo(2);
        long goldInTarget = java.util.stream.IntStream.range(0, USERS).filter(i -> i % 4 == 2 && i % 3 == 0).count();
        assertThat(snapshot(second).<Integer>read("$.data.totalCount")).isEqualTo((int) goldInTarget);
        assertThat(snapshot(snapshotId).<Integer>read("$.data.totalCount")).isEqualTo(expected.size());
        assertThat(allMembers(snapshotId)).isEqualTo(expected);
        assertThat(api.operator(HttpMethod.GET, "/api/v1/admin/audiences/" + audienceId, null)
                .<String>read("$.data.audience.latestSnapshotId")).isEqualTo(second);
    }

    @Test
    void fallsBackToMySqlWhenElasticsearchIsUnavailable() {
        com.example.marketing.audience.domain.rule.CandidateSearch down = new DownCandidateSearch();
        SnapshotWorker fallback = new SnapshotWorker(snapshotRepository, audienceRepository, factsLoader, down,
                ruleTrees, jobLock, lockKeys, java.time.Clock.systemUTC(), 2_000_000, meterRegistry);
        String snapshotId = requestSnapshot(createStatic(rule()));

        while (fallback.runOnce() > 0) {
            // also drains snapshots other tests left pending
        }

        Response done = snapshot(snapshotId);
        assertThat(done.<String>read("$.data.status")).isEqualTo("COMPLETED");
        assertThat(done.<Integer>read("$.data.scannedUsers")).as("full MySQL scan").isGreaterThanOrEqualTo(USERS);
        assertThat(allMembers(snapshotId)).isEqualTo(expected);

        var estimate = new com.example.marketing.audience.application.EstimateService(ruleTrees, factsLoader, down,
                meterRegistry, java.time.Clock.systemUTC()).estimate(objectMapper.convertValue(rule(),
                com.example.marketing.audience.domain.rule.RawRuleNode.class));
        assertThat(estimate.source()).isEqualTo(com.example.marketing.audience.application.EstimateService.Source.MYSQL);
        assertThat(estimate.exact()).isTrue();
        assertThat(estimate.estimatedCount()).isEqualTo(expected.size());
    }

    /** Elasticsearch is down. */
    private static final class DownCandidateSearch implements com.example.marketing.audience.domain.rule.CandidateSearch {

        @Override
        public Scan open(com.example.marketing.audience.domain.rule.RuleNode rule, Instant now) {
            throw down();
        }

        @Override
        public Count count(com.example.marketing.audience.domain.rule.RuleNode rule, Instant now) {
            throw down();
        }

        @Override
        public List<Long> sample(com.example.marketing.audience.domain.rule.RuleNode rule, Instant now, int size) {
            throw down();
        }

        private static CandidateSearchUnavailableException down() {
            return new CandidateSearchUnavailableException("connection refused", null);
        }
    }

    @Test
    void interruptedSnapshotIsRecomputedFromScratch() {
        String audienceId = createStatic(rule());
        String snapshotId = requestSnapshot(audienceId);
        long id = Long.parseLong(snapshotId);
        // a worker died while RUNNING: old heartbeat and a partial (wrong) member list
        jdbc.update("UPDATE audience_snapshot SET status = 'RUNNING', heartbeat_at = ?, started_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofMinutes(10))),
                Timestamp.from(Instant.now().minus(Duration.ofMinutes(11))), id);
        jdbc.update("INSERT INTO audience_snapshot_member (id, snapshot_id, user_id) VALUES (?, ?, ?)", id + 1, id, 42L);

        worker.runOnce();

        Response done = snapshot(snapshotId);
        assertThat(done.<String>read("$.data.status")).isEqualTo("COMPLETED");
        assertThat(allMembers(snapshotId)).isEqualTo(expected);
    }

    @Test
    void concurrentWorkersComputeEachSnapshotOnce() throws Exception {
        // finish snapshots other tests left pending, so the count below is only about these three
        while (worker.runOnce() > 0) {
            // drain
        }
        String audienceId = createStatic(rule());
        List<String> ids = List.of(requestSnapshot(audienceId), requestSnapshot(audienceId),
                requestSnapshot(audienceId));
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> runs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            runs.add(pool.submit(() -> {
                start.await();
                return worker.runOnce();
            }));
        }
        start.countDown();
        int computed = 0;
        for (Future<Integer> run : runs) {
            computed += run.get(2, TimeUnit.MINUTES);
        }
        pool.shutdown();

        assertThat(computed).as("each snapshot is computed by exactly one worker").isEqualTo(3);
        for (String id : ids) {
            assertThat(snapshot(id).<String>read("$.data.status")).isEqualTo("COMPLETED");
            Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM audience_snapshot_member WHERE snapshot_id = ?",
                    Integer.class, Long.parseLong(id));
            assertThat(rows).isEqualTo(expected.size());
        }
    }

    /**
     * The stale sweeps (run under the job lock by one replica) and the claims of other replicas touch the same rows.
     * Both must lock the primary key before the status index; a sweep that range-locked the status index first
     * deadlocked against claims (found in a full build, 2026-11-30).
     */
    @Test
    void staleSweepsAndClaimsNeverDeadlock() throws Exception {
        long base = 9_100_000_000_000L + ThreadLocalRandom.current().nextInt(1_000_000) * 1_000L;
        int pending = 60;
        Timestamp created = Timestamp.from(Instant.now());
        // as in production most snapshots are finished, which makes the status index selective: the sweeps then
        // scan that index (the plan that deadlocked) instead of the whole table
        List<Object[]> finished = new ArrayList<>();
        for (int i = 0; i < 3_000; i++) {
            finished.add(new Object[]{base + 100_000 + i, base, created, created});
        }
        jdbc.batchUpdate("INSERT INTO audience_snapshot (id, audience_id, version_no, purpose, status, created_by, "
                + "created_at, updated_at) VALUES (?, ?, 1, 'MANUAL', 'COMPLETED', 'deadlock-test', ?, ?)", finished);
        jdbc.execute("ANALYZE TABLE audience_snapshot");
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < pending; i++) {
            ids.add(base + i);
            jdbc.update("INSERT INTO audience_snapshot (id, audience_id, version_no, purpose, status, created_by, "
                    + "created_at, updated_at) VALUES (?, ?, 1, 'MANUAL', 'PENDING', 'deadlock-test', ?, ?)",
                    base + i, base, created, created);
        }
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> sweeps = pool.submit(() -> {
                start.await();
                for (int i = 0; i < 200; i++) {
                    Instant now = Instant.now();
                    snapshotRepository.resetStale(now.minus(Duration.ofMinutes(5)), now);
                    snapshotRepository.failStaleImports(now.minus(Duration.ofMinutes(5)), now,
                            now.plus(Duration.ofDays(30)));
                }
                return null;
            });
            List<Future<Integer>> claimers = new ArrayList<>();
            for (int t = 0; t < 3; t++) {
                int offset = t;
                claimers.add(pool.submit(() -> {
                    start.await();
                    int claimed = 0;
                    // claim, put back to PENDING by primary key, claim again: index entries keep moving between
                    // the PENDING and RUNNING ranges while the sweeps scan them
                    for (int round = 0; round < 20; round++) {
                        for (int i = offset; i < pending; i += 3) {
                            claimed += snapshotRepository.claim(ids.get(i), Instant.now()) ? 1 : 0;
                            jdbc.update("UPDATE audience_snapshot SET status = 'PENDING' WHERE id = ?", ids.get(i));
                        }
                    }
                    return claimed;
                }));
            }
            start.countDown();
            sweeps.get(2, TimeUnit.MINUTES);
            int claimed = 0;
            for (Future<Integer> claimer : claimers) {
                claimed += claimer.get(2, TimeUnit.MINUTES);
            }
            assertThat(claimed).as("every claim of a pending snapshot succeeds").isEqualTo(pending * 20);
        } finally {
            pool.shutdownNow();
            jdbc.update("DELETE FROM audience_snapshot WHERE audience_id = ?", base);
        }
    }

    @Test
    void manualSnapshotsAreForActiveStaticRuleAudiences() {
        Map<String, Object> body = Map.of("name", "dyn-" + UUID.randomUUID(), "type", "DYNAMIC", "ruleTree",
                Map.of("type", "ATTRIBUTE", "tag", "city", "operator", "EQ", "value", targetCity));
        String dynamic = api.operator(HttpMethod.POST, "/api/v1/admin/audiences", body).id();
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/audiences/" + dynamic + "/snapshots", null).code())
                .isEqualTo(20014);

        String disabled = createStatic(rule());
        api.operator(HttpMethod.POST, "/api/v1/admin/audiences/" + disabled + "/disable", null);
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/audiences/" + disabled + "/snapshots", null).code())
                .isEqualTo(20011);
    }

    @Test
    void theWorkerLeavesImportSnapshotsAloneAndFailsDeadImports() {
        // an import writes its own members (PRD AUD-010): the worker must neither compute nor recompute it
        java.time.Instant now = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        long audienceId = System.nanoTime();
        long waiting = audienceId + 1;
        long dead = audienceId + 2;
        snapshotRepository.insert(com.example.marketing.audience.domain.snapshot.Snapshot.pending(waiting, audienceId,
                null, com.example.marketing.audience.domain.snapshot.SnapshotPurpose.IMPORT, "op-1", now));
        snapshotRepository.insert(com.example.marketing.audience.domain.snapshot.Snapshot.pending(dead, audienceId,
                null, com.example.marketing.audience.domain.snapshot.SnapshotPurpose.IMPORT, "op-1", now));
        snapshotRepository.claim(dead, now);
        java.sql.Timestamp longAgo = java.sql.Timestamp.from(now.minus(Duration.ofMinutes(10)));
        jdbc.update("UPDATE audience_snapshot SET heartbeat_at = ?, created_at = ? WHERE id = ?", longAgo, longAgo,
                dead);

        worker.runOnce();
        assertThat(jdbc.queryForObject("SELECT status FROM audience_snapshot WHERE id = ?", String.class, waiting))
                .as("a fresh import is not claimed by the worker").isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT status FROM audience_snapshot WHERE id = ?", String.class, dead))
                .as("a silent import has died: failed, not recomputed").isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT error_message FROM audience_snapshot WHERE id = ?", String.class,
                dead)).isEqualTo("import interrupted");
    }
}
