package com.example.marketing.audience.infrastructure.es;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.example.marketing.audience.domain.rule.CandidateSearch;
import com.example.marketing.audience.domain.rule.RuleNode;
import com.example.marketing.common.es.EsIndexManager;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Candidates from {@code mkt_user_profile} (ADR-0009). Scans use a point in time and {@code search_after} on
 * {@code userId}, never {@code from + size} (CLAUDE.md 6.7); only ids are fetched.
 */
@Component
public class EsCandidateSearch implements CandidateSearch {

    static final String KEEP_ALIVE = "1m";
    private static final Logger log = LoggerFactory.getLogger(EsCandidateSearch.class);

    private final ElasticsearchClient client;
    private final EsIndexManager indices;
    private final EsRuleQueryTranslator translator;

    public EsCandidateSearch(ElasticsearchClient client, EsIndexManager indices, EsRuleQueryTranslator translator) {
        this.client = client;
        this.indices = indices;
        this.translator = translator;
    }

    @Override
    public Scan open(RuleNode rule, Instant now) {
        Query query = translator.translate(rule, now).query();
        try {
            indices.ensure(UserProfileDocuments.ALIAS);
            String pit = client.openPointInTime(p -> p.index(UserProfileDocuments.ALIAS)
                    .keepAlive(t -> t.time(KEEP_ALIVE))).id();
            return new PitScan(pit, query);
        } catch (IOException | RuntimeException e) {
            throw unavailable("open a candidate scan", e);
        }
    }

    @Override
    public Count count(RuleNode rule, Instant now) {
        EsRuleQueryTranslator.Translation translation = translator.translate(rule, now);
        try {
            indices.ensure(UserProfileDocuments.ALIAS);
            long count = client.count(c -> c.index(UserProfileDocuments.ALIAS).query(translation.query())).count();
            return new Count(count, translation.exact());
        } catch (IOException | RuntimeException e) {
            throw unavailable("count candidates", e);
        }
    }

    @Override
    public List<Long> sample(RuleNode rule, Instant now, int size) {
        Query query = translator.translate(rule, now).query();
        int seed = ThreadLocalRandom.current().nextInt();
        try {
            SearchResponse<Void> response = client.search(s -> s.index(UserProfileDocuments.ALIAS).size(size)
                    .source(src -> src.fetch(false))
                    .query(q -> q.functionScore(f -> f.query(query)
                            .functions(fn -> fn.randomScore(r -> r.seed(Integer.toString(seed)).field("userId"))))),
                    Void.class);
            return response.hits().hits().stream().map(hit -> Long.parseLong(hit.id())).toList();
        } catch (IOException | RuntimeException e) {
            throw unavailable("sample candidates", e);
        }
    }

    private static CandidateSearchUnavailableException unavailable(String action, Exception cause) {
        return new CandidateSearchUnavailableException("Cannot " + action + " in Elasticsearch: " + cause, cause);
    }

    private final class PitScan implements Scan {

        private final Query query;
        private String pit;
        private List<FieldValue> after;
        private boolean finished;

        PitScan(String pit, Query query) {
            this.pit = pit;
            this.query = query;
        }

        @Override
        public List<Long> next(int size) {
            if (finished) {
                return List.of();
            }
            try {
                String current = pit;
                List<FieldValue> searchAfter = after;
                SearchResponse<Void> response = client.search(s -> {
                    s.pit(p -> p.id(current).keepAlive(t -> t.time(KEEP_ALIVE))).size(size).query(query)
                            .source(src -> src.fetch(false))
                            .sort(so -> so.field(f -> f.field("userId").order(SortOrder.Asc)))
                            .trackTotalHits(t -> t.enabled(false));
                    if (searchAfter != null) {
                        s.searchAfter(searchAfter);
                    }
                    return s;
                }, Void.class);
                if (response.pitId() != null) {
                    pit = response.pitId();
                }
                List<Hit<Void>> hits = response.hits().hits();
                List<Long> ids = new ArrayList<>(hits.size());
                for (Hit<Void> hit : hits) {
                    ids.add(Long.parseLong(hit.id()));
                }
                if (hits.size() < size) {
                    finished = true;
                } else {
                    after = hits.get(hits.size() - 1).sort();
                }
                return ids;
            } catch (IOException | RuntimeException e) {
                throw unavailable("read candidates", e);
            }
        }

        @Override
        public void close() {
            try {
                String current = pit;
                client.closePointInTime(c -> c.id(current));
            } catch (IOException | RuntimeException e) {
                log.warn("Cannot close point in time: {}", e.toString());
            }
        }
    }
}
