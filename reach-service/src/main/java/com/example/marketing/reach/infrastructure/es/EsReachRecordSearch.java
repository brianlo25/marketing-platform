package com.example.marketing.reach.infrastructure.es;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.json.JsonData;
import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.es.EsIndexManager;
import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.ReachRecord;
import com.example.marketing.reach.domain.message.SkipReason;
import com.example.marketing.reach.domain.port.ReachRecordSearch;
import com.example.marketing.reach.domain.template.Channel;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Detail search on {@code mkt_reach_record} (PRD RCH-027): filters only, newest first
 * ({@code createdAt desc, messageId desc}), {@code search_after} paging with the two sort values as the cursor.
 */
@Component
public class EsReachRecordSearch implements ReachRecordSearch {

    private final ElasticsearchClient client;
    private final EsIndexManager indices;

    public EsReachRecordSearch(ElasticsearchClient client, EsIndexManager indices) {
        this.client = client;
        this.indices = indices;
    }

    @Override
    @SuppressWarnings("rawtypes")
    public CursorPage<ReachRecord> search(Query query) {
        int size = Math.max(1, Math.min(query.size(), MAX_SIZE));
        List<co.elastic.clients.elasticsearch._types.query_dsl.Query> filters = filters(query);
        List<FieldValue> after = cursor(query.cursor());
        try {
            indices.ensure(ReachRecordDocuments.ALIAS);
            SearchResponse<Map> response = client.search(s -> {
                s.index(ReachRecordDocuments.ALIAS).size(size)
                        .query(q -> q.bool(b -> b.filter(filters)))
                        .sort(so -> so.field(f -> f.field("createdAt").order(SortOrder.Desc)))
                        .sort(so -> so.field(f -> f.field("messageId").order(SortOrder.Desc)))
                        .trackTotalHits(t -> t.enabled(false));
                if (after != null) {
                    s.searchAfter(after);
                }
                return s;
            }, Map.class);
            List<Hit<Map>> hits = response.hits().hits();
            List<ReachRecord> items = new ArrayList<>(hits.size());
            for (Hit<Map> hit : hits) {
                items.add(record(hit.source()));
            }
            String next = hits.size() < size ? null : cursorOf(hits.get(hits.size() - 1).sort());
            return new CursorPage<>(items, next);
        } catch (IOException | RuntimeException e) {
            throw new SearchUnavailableException("Cannot search " + ReachRecordDocuments.ALIAS + ": " + e, e);
        }
    }

    private static List<co.elastic.clients.elasticsearch._types.query_dsl.Query> filters(Query query) {
        List<co.elastic.clients.elasticsearch._types.query_dsl.Query> filters = new ArrayList<>();
        if (query.taskId() != null) {
            filters.add(term("taskId", FieldValue.of(query.taskId())));
        }
        if (query.userId() != null) {
            filters.add(term("userId", FieldValue.of(query.userId())));
        }
        if (query.channel() != null) {
            filters.add(term("channel", FieldValue.of(query.channel().name())));
        }
        if (query.status() != null) {
            filters.add(term("status", FieldValue.of(query.status().name())));
        }
        if (query.skipReason() != null) {
            filters.add(term("skipReason", FieldValue.of(query.skipReason().name())));
        }
        if (query.from() != null || query.to() != null) {
            filters.add(co.elastic.clients.elasticsearch._types.query_dsl.Query.of(q -> q.range(r -> {
                r.field("createdAt");
                if (query.from() != null) {
                    r.gte(JsonData.of(query.from().toString()));
                }
                if (query.to() != null) {
                    r.lt(JsonData.of(query.to().toString()));
                }
                return r;
            })));
        }
        return filters;
    }

    private static co.elastic.clients.elasticsearch._types.query_dsl.Query term(String field, FieldValue value) {
        return co.elastic.clients.elasticsearch._types.query_dsl.Query.of(q -> q.term(t -> t.field(field)
                .value(value)));
    }

    /** Cursor {@code <createdAt epoch ms>_<messageId>}. */
    private static List<FieldValue> cursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        String[] parts = cursor.split("_");
        if (parts.length != 2) {
            throw new IllegalArgumentException("Invalid cursor");
        }
        return List.of(FieldValue.of(Long.parseLong(parts[0])), FieldValue.of(Long.parseLong(parts[1])));
    }

    private static String cursorOf(List<FieldValue> sort) {
        return sort.get(0).longValue() + "_" + sort.get(1).longValue();
    }

    private static ReachRecord record(Map<?, ?> source) {
        return new ReachRecord(longValue(source.get("messageId")), longValue(source.get("taskId")),
                longValue(source.get("executionId")), longValue(source.get("userId")),
                Channel.valueOf((String) source.get("channel")), MessageStatus.valueOf((String) source.get("status")),
                source.get("skipReason") == null ? null : SkipReason.valueOf((String) source.get("skipReason")),
                (String) source.get("failReason"), instant(source.get("planSendAt")), instant(source.get("sentAt")),
                instant(source.get("deliveredAt")), instant(source.get("openedAt")),
                instant(source.get("clickedAt")), instant(source.get("createdAt")));
    }

    private static Long longValue(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static Instant instant(Object value) {
        return value == null ? null : Instant.parse(value.toString());
    }
}
