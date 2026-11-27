package com.example.marketing.reach;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.port.ReachRecordIndex;
import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.infrastructure.es.ReachRecordDocuments;
import com.example.marketing.reach.support.Api;
import com.example.marketing.reach.support.Api.Response;
import com.example.marketing.reach.support.IntegrationTestBase;
import com.example.marketing.reach.support.RemoteStub;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code mkt_reach_record} (PRD RCH-026, RCH-029; ADR-0008): repeated syncs keep one document per message and
 * never roll back a newer state; a rebuild restores every message from MySQL.
 */
class ReachRecordIndexIT extends IntegrationTestBase {

    @Autowired
    private MessageRepository messages;
    @Autowired
    private ReachRecordIndex index;
    @Autowired
    private ElasticsearchClient client;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TestRestTemplate rest;

    @Test
    void repeatedSyncsAreIdempotentAndARebuildRestoresMySql() throws Exception {
        long taskId = RemoteStub.newId();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        List<ReachMessage> rows = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            long id = taskId + i;
            rows.add(ReachMessage.builder().id(id).taskId(taskId).executionId(taskId).dedupKey("T:" + id)
                    .userId(id).channel(Channel.IN_APP).status(MessageStatus.DELIVERED).planSendAt(now)
                    .expireAt(now.plusSeconds(3600)).sentAt(now).deliveredAt(now).createdAt(now).updatedAt(now)
                    .build());
        }
        messages.insertIgnore(rows);
        List<Long> ids = rows.stream().map(ReachMessage::getId).toList();
        index.index(ids);
        index.index(ids);
        messages.applyReceipt(ids.get(0), MessageStatus.CLICKED, now.plusSeconds(1), null);
        index.index(List.of(ids.get(0)));
        refresh();
        assertThat(count(taskId)).as("one document per message").isEqualTo(30);
        assertThat(status(ids.get(0))).isEqualTo("CLICKED");

        // the read model loses documents; a rebuild copies MySQL again
        client.delete(d -> d.index(ReachRecordDocuments.ALIAS).id(ids.get(5).toString()));
        Api api = new Api(rest);
        Response started = api.admin(HttpMethod.POST, "/api/v1/admin/es/indices/mkt_reach_record/rebuild", "ADMIN",
                null);
        assertThat(started.code()).as(started.toString()).isZero();
        String jobId = started.read("$.data.id");
        await().atMost(Duration.ofMinutes(2)).until(() -> !"RUNNING".equals(api.admin(HttpMethod.GET,
                "/api/v1/admin/es/rebuild-jobs/" + jobId, "ADMIN", null).<String>read("$.data.status")));
        assertThat(api.admin(HttpMethod.GET, "/api/v1/admin/es/rebuild-jobs/" + jobId, "ADMIN", null)
                .<String>read("$.data.status")).isEqualTo("COMPLETED");
        refresh();
        assertThat(count(taskId)).isEqualTo(30);
        assertThat(status(ids.get(0))).isEqualTo("CLICKED");
        long mysql = jdbc.queryForObject("SELECT COUNT(*) FROM reach_message", Long.class);
        assertThat(client.count(c -> c.index(ReachRecordDocuments.ALIAS)).count()).isGreaterThanOrEqualTo(mysql);
    }

    private void refresh() throws Exception {
        client.indices().refresh(r -> r.index(ReachRecordDocuments.ALIAS));
    }

    private long count(long taskId) throws Exception {
        return client.count(c -> c.index(ReachRecordDocuments.ALIAS)
                .query(q -> q.term(t -> t.field("taskId").value(taskId)))).count();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private String status(long messageId) throws Exception {
        var response = client.get(g -> g.index(ReachRecordDocuments.ALIAS).id(Long.toString(messageId)), Map.class);
        return (String) ((Map<String, Object>) response.source()).get("status");
    }
}
