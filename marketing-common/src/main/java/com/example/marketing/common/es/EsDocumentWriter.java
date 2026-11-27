package com.example.marketing.common.es;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.VersionType;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkOperation;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Bulk writes with external versioning (ADR-0008): {@code version} is the MySQL read time and
 * {@code version_type=external_gte}, so a repeated write is harmless and an older read is rejected by
 * Elasticsearch (409) and skipped. Writes go to every index behind the alias and its rebuild alias. Refresh is
 * never forced.
 */
public class EsDocumentWriter {

    private static final int CONFLICT = 409;

    private final ElasticsearchClient client;
    private final EsIndexManager indices;
    private final EsProperties properties;
    private final MeterRegistry meterRegistry;

    public EsDocumentWriter(ElasticsearchClient client, EsIndexManager indices, EsProperties properties,
                            MeterRegistry meterRegistry) {
        this.client = client;
        this.indices = indices;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
    }

    /**
     * Writes to the alias (and the rebuild target, if any).
     *
     * @return documents skipped because ES already had a newer or equal version
     * @throws EsWriteException when any document failed for another reason (the caller retries)
     */
    public int write(String alias, List<EsDocument> documents) {
        if (documents.isEmpty()) {
            return 0;
        }
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "ok";
        try {
            Set<String> targets = indices.writeTargets(alias);
            int conflicts = 0;
            for (String index : targets) {
                conflicts += writeIndex(index, documents);
            }
            if (conflicts > 0) {
                outcome = "conflict";
                meterRegistry.counter("mkt_es_version_conflicts_total", "index", alias).increment(conflicts);
            }
            return conflicts;
        } catch (RuntimeException e) {
            outcome = "error";
            throw e;
        } finally {
            sample.stop(meterRegistry.timer("mkt_es_sync_seconds", "index", alias, "outcome", outcome));
        }
    }

    /**
     * Writes straight into one physical index (rebuild).
     *
     * @return version conflicts (skipped documents)
     */
    public int writeIndex(String index, List<EsDocument> documents) {
        int conflicts = 0;
        for (int from = 0; from < documents.size(); from += properties.bulkMaxDocuments()) {
            List<EsDocument> chunk = documents.subList(from,
                    Math.min(documents.size(), from + properties.bulkMaxDocuments()));
            List<BulkOperation> operations = new ArrayList<>(chunk.size());
            for (EsDocument document : chunk) {
                operations.add(BulkOperation.of(b -> b.index(i -> i.index(index).id(document.id())
                        .version(document.version()).versionType(VersionType.ExternalGte)
                        .document(document.source()))));
            }
            BulkResponse response;
            try {
                response = client.bulk(b -> b.operations(operations));
            } catch (IOException e) {
                throw new EsWriteException("Bulk request to " + index + " failed", e);
            }
            if (!response.errors()) {
                continue;
            }
            List<String> failures = new ArrayList<>();
            for (BulkResponseItem item : response.items()) {
                if (item.error() == null) {
                    continue;
                }
                if (item.status() == CONFLICT) {
                    conflicts++;
                } else if (failures.size() < 5) {
                    failures.add(item.id() + ": " + item.error().type() + " " + item.error().reason());
                }
            }
            if (!failures.isEmpty()) {
                throw new EsWriteException("Bulk write to " + index + " failed for " + failures, null);
            }
        }
        return conflicts;
    }
}
