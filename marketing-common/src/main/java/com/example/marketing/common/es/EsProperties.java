package com.example.marketing.common.es;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code mkt.es.*} settings (docs/design/06-es-index.md section 0.3). Disabled unless a service turns it on.
 *
 * @param enabled               whether the Elasticsearch read-model components are created
 * @param writeTargetCacheTtl   how long the write targets of an alias (alias + rebuild alias) are cached
 * @param rebuildStartDelay     wait after creating the rebuild index before reading MySQL, at least the cache TTL
 * @param rebuildBatchSize      documents read from MySQL and written per bulk request during a rebuild
 * @param bulkMaxDocuments      documents per bulk request
 * @param rebuildStaleAfter     a RUNNING rebuild job without heartbeat for this long counts as interrupted
 * @param ensureWait            how long a replica waits for another replica that is creating the index
 */
@ConfigurationProperties("mkt.es")
public record EsProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("5s") Duration writeTargetCacheTtl,
        @DefaultValue("6s") Duration rebuildStartDelay,
        @DefaultValue("500") int rebuildBatchSize,
        @DefaultValue("500") int bulkMaxDocuments,
        @DefaultValue("60s") Duration rebuildStaleAfter,
        @DefaultValue("30s") Duration ensureWait) {
}
