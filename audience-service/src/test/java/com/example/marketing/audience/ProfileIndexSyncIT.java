package com.example.marketing.audience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import co.elastic.clients.elasticsearch.core.GetResponse;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.audience.infrastructure.es.UserProfileDocuments;
import com.example.marketing.audience.support.Api;
import com.example.marketing.audience.support.Api.Response;
import com.example.marketing.audience.support.IntegrationTestBase;
import com.example.marketing.audience.support.TestUsers;
import com.example.marketing.audience.support.TestUsers.Profile;
import com.example.marketing.common.es.EsDocument;
import com.example.marketing.common.es.EsDocumentWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code mkt_user_profile} read model (PRD AUD-014, AUD-016; ADR-0008): every MySQL change reaches Elasticsearch
 * through the outbox and {@code GID_AUDIENCE_ES_SYNC}; repeated and out-of-order syncs never duplicate or roll
 * back a document; a rebuild restores the index from MySQL.
 */
class ProfileIndexSyncIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RocketMQTemplate rocketMQTemplate;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private EsDocumentWriter writer;

    @Test
    void profileBehaviourAndTagChangesReachTheIndex() throws Exception {
        Api api = new Api(rest);
        long userId = TestUsers.newRange();
        Map<String, Object> registered = new LinkedHashMap<>();
        registered.put("userId", Long.toString(userId));
        registered.put("registerAt", Instant.now().minus(Duration.ofDays(2)).toString());
        registered.put("memberLevel", "SILVER");
        registered.put("gender", "F");
        registered.put("birthDate", "1990-05-20");
        registered.put("city", "高雄市");
        registered.put("updatedAt", Instant.now().toString());
        send(MqTopics.USER_EVENT, "USER_REGISTERED", registered);

        Map<String, Object> doc = awaitDocument(userId, d -> "SILVER".equals(d.get("memberLevel")));
        assertThat(doc).containsEntry("city", "高雄市").containsEntry("birthDate", "1990-05-20")
                .containsEntry("totalOrderCount", 0);

        send(MqTopics.USER_EVENT, "CART_ADD", Map.of("userId", Long.toString(userId), "skuId", "sku-1",
                "quantity", 1));
        awaitDocument(userId, d -> ((List<?>) d.get("behaviors")).size() == 1);

        String code = "segment_" + Long.toHexString(userId);
        assertThat(api.admin(HttpMethod.POST, "/api/v1/admin/tags", "ADMIN",
                Map.of("code", code, "name", "segment", "dataType", "STRING")).status()).isEqualTo(200);
        assertThat(api.admin(HttpMethod.PUT, "/api/v1/admin/tags/" + code + "/values", "ADMIN",
                List.of(Map.of("userId", Long.toString(userId), "value", "loyal"))).status()).isEqualTo(200);
        Map<String, Object> tagged = awaitDocument(userId, d -> !((List<?>) d.get("tags")).isEmpty());
        assertThat((List<?>) tagged.get("tags")).singleElement()
                .isEqualTo(Map.of("code", code, "str", "loyal"));
    }

    @Test
    void repeatedAndOutOfOrderSyncsKeepTheNewestDocument() throws Exception {
        long userId = TestUsers.newRange();
        TestUsers.insertProfiles(jdbc, List.of(new Profile(userId, "GOLD", "台南市", null,
                Instant.now().minus(Duration.ofDays(50)), 3)));
        // the same change notice delivered three times (MQ at-least-once, DLQ resend)
        for (int i = 0; i < 3; i++) {
            send(MqTopics.AUDIENCE_PROFILE_CHANGED, "PROFILE", Map.of("userIds", List.of(Long.toString(userId))));
        }
        awaitDocument(userId, d -> "台南市".equals(d.get("city")));
        refreshUserProfiles();
        assertThat(elasticsearchClient.count(c -> c.index(UserProfileDocuments.ALIAS)
                .query(q -> q.term(t -> t.field("userId").value(userId)))).count()).isEqualTo(1);

        // an older read (e.g. a slow consumer) arrives after the newer one: Elasticsearch rejects it
        int conflicts = writer.write(UserProfileDocuments.ALIAS, List.of(new EsDocument(Long.toString(userId),
                Instant.now().minus(Duration.ofMinutes(5)).toEpochMilli(),
                Map.of("userId", userId, "city", "舊資料市", "totalOrderCount", 0))));
        assertThat(conflicts).isEqualTo(1);
        assertThat(document(userId)).containsEntry("city", "台南市").containsEntry("totalOrderCount", 3);
    }

    @Test
    void rebuildRestoresTheIndexFromMySql() throws Exception {
        Api api = new Api(rest);
        long base = TestUsers.newRange();
        List<Profile> profiles = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            profiles.add(new Profile(base + i, "NORMAL", "花蓮市", null, Instant.now().minus(Duration.ofDays(9)), 0));
        }
        TestUsers.insertProfiles(jdbc, profiles);
        indexUsers(List.of(base, base + 1));
        // the read model lost a document and never saw the others
        elasticsearchClient.delete(d -> d.index(UserProfileDocuments.ALIAS).id(Long.toString(base)));

        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/es/indices/mkt_user_profile/rebuild", null).status())
                .as("ADMIN only").isEqualTo(403);
        assertThat(api.admin(HttpMethod.POST, "/api/v1/admin/es/indices/mkt_other/rebuild", "ADMIN", null).code())
                .isEqualTo(90012);
        Response started = api.admin(HttpMethod.POST, "/api/v1/admin/es/indices/mkt_user_profile/rebuild", "ADMIN",
                null);
        assertThat(started.status()).as(started.toString()).isEqualTo(200);
        String jobId = started.read("$.data.id");

        await().atMost(Duration.ofMinutes(2)).pollInterval(Duration.ofMillis(500)).until(() -> !"RUNNING".equals(
                api.admin(HttpMethod.GET, "/api/v1/admin/es/rebuild-jobs/" + jobId, "ADMIN", null)
                        .<String>read("$.data.status")));
        Response job = api.admin(HttpMethod.GET, "/api/v1/admin/es/rebuild-jobs/" + jobId, "ADMIN", null);
        assertThat(job.<String>read("$.data.status")).as(job.toString()).isEqualTo("COMPLETED");
        // every MySQL user at the time of the rebuild (other tests' users included)
        // long values are written as strings (platform JSON convention)
        long processed = Long.parseLong(job.read("$.data.processed"));
        assertThat(processed).isGreaterThanOrEqualTo(60);

        refreshUserProfiles();
        assertThat(elasticsearchClient.count(c -> c.index(UserProfileDocuments.ALIAS)
                .query(q -> q.range(r -> r.field("userId").gte(co.elastic.clients.json.JsonData.of(base))
                        .lt(co.elastic.clients.json.JsonData.of(base + 60))))).count()).isEqualTo(60);
        assertThat(document(base)).containsEntry("city", "花蓮市");
        Response indices = api.admin(HttpMethod.GET, "/api/v1/admin/es/indices", "ADMIN", null);
        assertThat(indices.<List<String>>read("$.data[0].indices")).singleElement().asString()
                .startsWith("mkt_user_profile_v1_");
        assertThat(Long.parseLong(indices.read("$.data[0].documents"))).isGreaterThanOrEqualTo(processed);
    }

    private void send(String topic, String type, Map<String, Object> payload) throws Exception {
        long eventId = ThreadLocalRandom.current().nextLong(1L << 50, 1L << 62);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", Long.toString(eventId));
        envelope.put("eventType", type);
        envelope.put("occurredAt", Instant.now().toString());
        envelope.put("source", "test");
        envelope.put("schemaVersion", 1);
        envelope.put("payload", payload);
        rocketMQTemplate.getProducer().send(new Message(topic, type, Long.toString(eventId),
                objectMapper.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8)));
    }

    private Map<String, Object> awaitDocument(long userId, java.util.function.Predicate<Map<String, Object>> ready)
            throws IOException {
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).until(() -> {
            Map<String, Object> doc = document(userId);
            return doc != null && ready.test(doc);
        });
        return document(userId);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> document(long userId) throws IOException {
        GetResponse<Map> response = elasticsearchClient.get(g -> g.index(UserProfileDocuments.ALIAS)
                .id(Long.toString(userId)), Map.class);
        return response.found() ? (Map<String, Object>) response.source() : null;
    }
}
