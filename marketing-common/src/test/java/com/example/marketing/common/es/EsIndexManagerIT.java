package com.example.marketing.common.es;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.lock.JobLock;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.Role;
import com.example.marketing.common.test.Containers;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.http.HttpHost;
import org.elasticsearch.client.RestClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;

/**
 * Index lifecycle, versioned writes and rebuild against a real Elasticsearch (ADR-0008).
 */
class EsIndexManagerIT {

    private static final String ALIAS = "mkt_test_doc";
    private static final GenericContainer<?> ES = Containers.elasticsearch();
    private static RestClient restClient;
    private static ElasticsearchClient client;

    private final JobLock lock = (key, task) -> {
        task.run();
        return true;
    };
    private final EsProperties properties = new EsProperties(true, Duration.ofMillis(200), Duration.ofMillis(400),
            50, 500, Duration.ofSeconds(60), Duration.ofSeconds(5));
    private final InMemoryStore store = new InMemoryStore();
    private EsIndexManager manager;
    private EsDocumentWriter writer;

    @BeforeAll
    static void start() {
        ES.start();
        restClient = RestClient.builder(HttpHost.create(Containers.elasticsearchUri(ES))).build();
        client = new ElasticsearchClient(new RestClientTransport(restClient, new JacksonJsonpMapper()));
    }

    @AfterAll
    static void stop() throws IOException {
        restClient.close();
        ES.stop();
    }

    @BeforeEach
    void clean() throws IOException {
        // ES 8 refuses wildcard deletes (action.destructive_requires_name), so delete by name
        for (String index : client.indices().get(g -> g.index(ALIAS + "*").allowNoIndices(true)).result().keySet()) {
            client.indices().delete(d -> d.index(index));
        }
        manager = manager(EsIndexDefinition.load(ALIAS));
        writer = new EsDocumentWriter(client, manager, properties, new SimpleMeterRegistry());
    }

    @Test
    void createsTheVersionedIndexBehindTheAliasAndEnforcesTheStrictMapping() throws IOException {
        manager.ensure(ALIAS);

        assertThat(manager.indicesOf(ALIAS)).containsExactly("mkt_test_doc_v1");
        assertThatThrownBy(() -> writer.write(ALIAS, List.of(new EsDocument("1", 1,
                Map.of("docId", 1, "name", "a", "unknown", "x")))))
                .as("dynamic: strict rejects unmapped fields").isInstanceOf(EsWriteException.class)
                .hasMessageContaining("strict_dynamic_mapping_exception");
        // a second ensure (another replica start) changes nothing
        manager(EsIndexDefinition.load(ALIAS)).ensure(ALIAS);
        assertThat(manager.indicesOf(ALIAS)).containsExactly("mkt_test_doc_v1");
    }

    @Test
    void repeatedAndOlderWritesNeverMoveADocumentBack() throws IOException {
        assertThat(writer.write(ALIAS, List.of(doc(1, 100, "new")))).isZero();
        assertThat(writer.write(ALIAS, List.of(doc(1, 100, "new")))).as("same version: idempotent").isZero();
        assertThat(writer.write(ALIAS, List.of(doc(1, 50, "old")))).as("older read is rejected").isEqualTo(1);
        refresh();

        assertThat(count()).isEqualTo(1);
        assertThat(name(1)).isEqualTo("new");
    }

    @Test
    void aNewMappingVersionIsReindexedAndTheAliasSwitched() throws IOException {
        writer.write(ALIAS, List.of(doc(1, 1, "a"), doc(2, 1, "b")));
        refresh();

        EsIndexDefinition v2 = new EsIndexDefinition(ALIAS, 2, """
                {"settings": {"number_of_shards": 1, "number_of_replicas": 0},
                 "mappings": {"_meta": {"version": 2}, "dynamic": "strict",
                   "properties": {"docId": {"type": "long"}, "name": {"type": "keyword"},
                                  "city": {"type": "keyword"}}}}
                """, "1s");
        EsIndexManager upgraded = manager(v2);
        upgraded.ensure(ALIAS);

        assertThat(upgraded.indicesOf(ALIAS)).containsExactly("mkt_test_doc_v2");
        assertThat(client.indices().exists(e -> e.index("mkt_test_doc_v1")).value()).isFalse();
        assertThat(count()).isEqualTo(2);
        new EsDocumentWriter(client, upgraded, properties, new SimpleMeterRegistry())
                .write(ALIAS, List.of(new EsDocument("3", 1, Map.of("docId", 3, "name", "c", "city", "Taipei"))));
    }

    @Test
    void rebuildCopiesMySqlAndKeepsChangesMadeDuringTheRebuild() throws Exception {
        writer.write(ALIAS, List.of(doc(999, 1, "stale only in ES")));
        CountDownLatch firstPage = new CountDownLatch(1);
        CountDownLatch concurrentWriteDone = new CountDownLatch(1);
        EsRebuildSource source = new EsRebuildSource() {
            @Override
            public String alias() {
                return ALIAS;
            }

            @Override
            public Page page(Long after, int size) {
                long from = after == null ? 1 : after + 1;
                long to = Math.min(120, from + size - 1);
                List<EsDocument> documents = new ArrayList<>();
                for (long id = from; id <= to; id++) {
                    documents.add(doc(id, 10, "mysql"));
                }
                if (after == null) {
                    firstPage.countDown();
                    await(concurrentWriteDone);
                }
                return new Page(documents, to < 120 ? to : null);
            }
        };
        EsRebuildService rebuilds = new EsRebuildService(manager, writer, List.of(source), store, lock, () -> 1L,
                Runnable::run, properties, Clock.systemUTC());
        EsRebuildJob job = new EsRebuildJob();
        job.setId(1L);
        job.setIndexAlias(ALIAS);
        job.setStatus(EsRebuildJob.RUNNING);
        job.setHeartbeatAt(Instant.now());
        store.insert(job);

        Thread rebuild = new Thread(() -> rebuilds.runLocked(1L, ALIAS));
        rebuild.start();
        assertThat(firstPage.await(30, TimeUnit.SECONDS)).isTrue();
        // a sync event during the rebuild: newer than the rebuild read, written to both indices
        writer.write(ALIAS, List.of(doc(7, 20, "changed during rebuild"), doc(500, 20, "created during rebuild")));
        concurrentWriteDone.countDown();
        rebuild.join(60_000);

        assertThat(store.findById(1).orElseThrow().getStatus()).as(store.findById(1).orElseThrow().getErrorMessage())
                .isEqualTo(EsRebuildJob.COMPLETED);
        assertThat(store.findById(1).orElseThrow().getProcessed()).isEqualTo(120);
        assertThat(manager.indicesOf(ALIAS)).singleElement().asString().startsWith("mkt_test_doc_v1_");
        assertThat(manager.indicesOf(EsIndexNames.rebuildAlias(ALIAS))).isEmpty();
        refresh();
        assertThat(count()).as("120 from MySQL + 1 created during the rebuild; the stale ES-only doc is gone")
                .isEqualTo(121);
        assertThat(name(7)).isEqualTo("changed during rebuild");
        assertThat(name(999)).isNull();
    }

    @Test
    void onlyOneRebuildPerIndexAtATime() {
        manager.ensure(ALIAS);
        EsRebuildSource source = new EsRebuildSource() {
            @Override
            public String alias() {
                return ALIAS;
            }

            @Override
            public Page page(Long after, int size) {
                return new Page(List.of(), null);
            }
        };
        EsRebuildService rebuilds = new EsRebuildService(manager, writer, List.of(source), store, lock,
                new AtomicLong(10)::incrementAndGet, task -> { }, properties, Clock.systemUTC());
        AdminPrincipal admin = new AdminPrincipal("admin-1", Role.ADMIN);

        rebuilds.start(ALIAS, admin);
        assertThatThrownBy(() -> rebuilds.start(ALIAS, admin)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.ES_REBUILD_RUNNING));
        assertThatThrownBy(() -> rebuilds.start("mkt_other", admin)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.ES_INDEX_NOT_FOUND));
    }

    private EsIndexManager manager(EsIndexDefinition definition) {
        return new EsIndexManager(client, List.of(definition), lock, "mkt:test:lock", properties,
                Clock.systemUTC());
    }

    private static EsDocument doc(long id, long version, String name) {
        return new EsDocument(Long.toString(id), version, Map.of("docId", id, "name", name));
    }

    private static void refresh() throws IOException {
        client.indices().refresh(r -> r.index(ALIAS));
    }

    private static long count() throws IOException {
        return client.count(c -> c.index(ALIAS)).count();
    }

    @SuppressWarnings("unchecked")
    private static String name(long id) throws IOException {
        var response = client.get(g -> g.index(ALIAS).id(Long.toString(id)), Map.class);
        return response.found() ? (String) ((Map<String, Object>) response.source()).get("name") : null;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static final class InMemoryStore implements EsRebuildJobStore {

        private final Map<Long, EsRebuildJob> jobs = new ConcurrentHashMap<>();

        @Override
        public void insert(EsRebuildJob job) {
            jobs.put(job.getId(), job);
        }

        @Override
        public Optional<EsRebuildJob> findById(long id) {
            return Optional.ofNullable(jobs.get(id));
        }

        @Override
        public Optional<EsRebuildJob> findAlive(String alias, Instant aliveAfter) {
            return jobs.values().stream().filter(j -> j.getIndexAlias().equals(alias)
                    && EsRebuildJob.RUNNING.equals(j.getStatus()) && j.getHeartbeatAt().isAfter(aliveAfter))
                    .findFirst();
        }

        @Override
        public void target(long id, String targetIndex, Instant now) {
            jobs.get(id).setTargetIndex(targetIndex);
        }

        @Override
        public void progress(long id, long processed, Instant now) {
            jobs.get(id).setProcessed(processed);
            jobs.get(id).setHeartbeatAt(now);
        }

        @Override
        public void complete(long id, long processed, Instant now) {
            jobs.get(id).setProcessed(processed);
            jobs.get(id).setStatus(EsRebuildJob.COMPLETED);
        }

        @Override
        public void fail(long id, String error, Instant now) {
            jobs.get(id).setStatus(EsRebuildJob.FAILED);
            jobs.get(id).setErrorMessage(error);
        }

        @Override
        public int failOthers(String alias, long currentId, Instant now) {
            return 0;
        }
    }
}
