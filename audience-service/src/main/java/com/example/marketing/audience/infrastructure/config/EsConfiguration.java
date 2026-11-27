package com.example.marketing.audience.infrastructure.config;

import com.example.marketing.audience.infrastructure.es.UserProfileDocuments;
import com.example.marketing.common.es.EsIndexDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Elasticsearch indices owned by audience-service (docs/design/06-es-index.md section 1).
 */
@Configuration(proxyBeanMethods = false)
public class EsConfiguration {

    @Bean
    public EsIndexDefinition userProfileIndex() {
        return EsIndexDefinition.load(UserProfileDocuments.ALIAS);
    }
}
