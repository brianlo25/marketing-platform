package com.example.marketing.common.es;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.lock.JobLock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.elasticsearch.ElasticsearchClientAutoConfiguration;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Elasticsearch read-model support (CLAUDE.md 6.7, ADR-0008): index lifecycle, versioned bulk writes, rebuilds
 * and the admin API. Enabled with {@code mkt.es.enabled=true}; requires the {@code es_rebuild_job} table, a
 * {@link JobLock} and one {@link EsIndexDefinition} bean per index.
 */
@AutoConfiguration(after = ElasticsearchClientAutoConfiguration.class)
@ConditionalOnClass({ElasticsearchClient.class, SqlSessionTemplate.class})
@ConditionalOnProperty(prefix = "mkt.es", name = "enabled", havingValue = "true")
@ConditionalOnBean(ElasticsearchClient.class)
@EnableConfigurationProperties(EsProperties.class)
public class EsAutoConfiguration {

    @Bean
    public EsIndexManager esIndexManager(ElasticsearchClient client, List<EsIndexDefinition> definitions,
                                         ObjectProvider<JobLock> jobLock,
                                         @Value("${spring.application.name}") String applicationName,
                                         EsProperties properties, Clock clock) {
        String service = applicationName.replace("-service", "");
        return new EsIndexManager(client, definitions, jobLock.getIfAvailable(), "mkt:" + service + ":lock",
                properties, clock);
    }

    @Bean
    public EsDocumentWriter esDocumentWriter(ElasticsearchClient client, EsIndexManager indices,
                                             EsProperties properties, ObjectProvider<MeterRegistry> meterRegistry) {
        return new EsDocumentWriter(client, indices, properties,
                meterRegistry.getIfAvailable(SimpleMeterRegistry::new));
    }

    @Bean
    @ConditionalOnMissingBean
    public EsRebuildJobStore esRebuildJobStore(SqlSessionTemplate sqlSessionTemplate) {
        return EsRebuildJobMapper.store(sqlSessionTemplate.getMapper(EsRebuildJobMapper.class));
    }

    /**
     * The rebuild runs on its own single thread (not a shared executor bean, which would replace Spring Boot's
     * application task executor).
     */
    @Bean(destroyMethod = "close")
    public EsRebuildService esRebuildService(EsIndexManager indices, EsDocumentWriter writer,
                                             List<EsRebuildSource> sources, EsRebuildJobStore store,
                                             JobLock jobLock, IdGenerator idGenerator, EsProperties properties,
                                             Clock clock) {
        ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "es-rebuild");
            thread.setDaemon(true);
            return thread;
        });
        return new EsRebuildService(indices, writer, sources, store, jobLock, idGenerator, executor, properties,
                clock);
    }

    /**
     * Creates or upgrades the indices once the application is up; failures are retried on first use.
     */
    @Bean
    public ApplicationListener<ApplicationReadyEvent> esIndexInitializer(EsIndexManager indices) {
        return event -> indices.ensureAll();
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class EsWebConfiguration {

        @Bean
        public EsAdminController esAdminController(EsIndexManager indices, EsRebuildService rebuilds,
                                                   ObjectProvider<AuditLogWriter> auditLog) {
            return new EsAdminController(indices, rebuilds, auditLog);
        }
    }
}
