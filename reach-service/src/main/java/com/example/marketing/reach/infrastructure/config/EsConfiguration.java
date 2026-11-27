package com.example.marketing.reach.infrastructure.config;

import com.example.marketing.common.es.EsIndexDefinition;
import com.example.marketing.reach.infrastructure.es.ReachRecordDocuments;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Elasticsearch indices owned by reach-service (docs/design/06-es-index.md section 2).
 */
@Configuration(proxyBeanMethods = false)
public class EsConfiguration {

    @Bean
    public EsIndexDefinition reachRecordIndex() {
        return EsIndexDefinition.load(ReachRecordDocuments.ALIAS);
    }
}
