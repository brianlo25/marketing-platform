package com.example.marketing.reach.infrastructure.es;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.aggregations.Aggregate;
import co.elastic.clients.elasticsearch._types.aggregations.Aggregation;
import co.elastic.clients.elasticsearch._types.aggregations.CalendarInterval;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.json.JsonData;
import com.example.marketing.common.es.EsIndexManager;
import com.example.marketing.reach.domain.port.ReachRecordSearch.SearchUnavailableException;
import com.example.marketing.reach.domain.port.ReachRecordSummary;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Outcome summary with Elasticsearch aggregations (PRD RCH-028, docs/design/06-es-index.md section 2.3): filter
 * by task / channel / business days, bucket by {@code channel} (terms) or {@code sendDate} (daily histogram), and
 * count the reached states with {@code exists} filters.
 */
@Component
public class EsReachRecordSummary implements ReachRecordSummary {

    private final ElasticsearchClient client;
    private final EsIndexManager indices;

    public EsReachRecordSummary(ElasticsearchClient client, EsIndexManager indices) {
        this.client = client;
        this.indices = indices;
    }

    @Override
    public List<Row> summarize(Query query) {
        List<co.elastic.clients.elasticsearch._types.query_dsl.Query> filters = new ArrayList<>();
        if (query.taskId() != null) {
            filters.add(co.elastic.clients.elasticsearch._types.query_dsl.Query.of(q -> q.term(t -> t.field("taskId").value(FieldValue.of(query.taskId())))));
        }
        if (query.channel() != null) {
            filters.add(co.elastic.clients.elasticsearch._types.query_dsl.Query.of(q -> q.term(t -> t.field("channel").value(query.channel().name()))));
        }
        if (query.from() != null || query.to() != null) {
            filters.add(co.elastic.clients.elasticsearch._types.query_dsl.Query.of(q -> q.range(r -> {
                r.field("sendDate");
                if (query.from() != null) {
                    r.gte(JsonData.of(query.from().toString()));
                }
                if (query.to() != null) {
                    r.lte(JsonData.of(query.to().toString()));
                }
                return r;
            })));
        }
        Map<String, Aggregation> metrics = new LinkedHashMap<>();
        metrics.put("sent", exists("sentAt"));
        metrics.put("delivered", exists("deliveredAt"));
        metrics.put("opened", exists("openedAt"));
        metrics.put("clicked", exists("clickedAt"));
        metrics.put("converted", Aggregation.of(a -> a.filter(f -> f.term(t -> t.field("converted").value(true)))));
        metrics.put("amount", Aggregation.of(a -> a.sum(s -> s.field("conversionAmount"))));
        Aggregation buckets = query.groupBy() == GroupBy.DAY
                ? Aggregation.of(a -> a.dateHistogram(h -> h.field("sendDate").calendarInterval(CalendarInterval.Day)
                        .format("yyyy-MM-dd").minDocCount(1)).aggregations(metrics))
                : Aggregation.of(a -> a.terms(t -> t.field("channel").size(10)).aggregations(metrics));
        try {
            indices.ensure(ReachRecordDocuments.ALIAS);
            SearchResponse<Void> response = client.search(s -> s.index(ReachRecordDocuments.ALIAS).size(0)
                    .query(q -> q.bool(b -> b.filter(filters))).aggregations("groups", buckets), Void.class);
            Aggregate groups = response.aggregations().get("groups");
            List<Row> rows = new ArrayList<>();
            if (groups.isDateHistogram()) {
                groups.dateHistogram().buckets().array().forEach(b -> rows.add(row(b.keyAsString(), b.docCount(),
                        b.aggregations())));
            } else {
                groups.sterms().buckets().array().forEach(b -> rows.add(row(b.key().stringValue(), b.docCount(),
                        b.aggregations())));
            }
            return rows;
        } catch (IOException | RuntimeException e) {
            throw new SearchUnavailableException("Cannot summarize " + ReachRecordDocuments.ALIAS + ": " + e, e);
        }
    }

    private static Aggregation exists(String field) {
        return Aggregation.of(a -> a.filter(f -> f.exists(e -> e.field(field))));
    }

    private static Row row(String key, long docCount, Map<String, Aggregate> aggs) {
        double amount = aggs.get("amount").sum().value();
        return Row.of(key, docCount, count(aggs, "sent"), count(aggs, "delivered"), count(aggs, "opened"),
                count(aggs, "clicked"), count(aggs, "converted"),
                BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP));
    }

    private static long count(Map<String, Aggregate> aggs, String name) {
        return aggs.get(name).filter().docCount();
    }
}
