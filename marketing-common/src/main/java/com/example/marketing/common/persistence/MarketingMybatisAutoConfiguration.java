package com.example.marketing.common.persistence;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.boot.autoconfigure.ConfigurationCustomizer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Registers the mappers shipped by marketing-common ({@code classpath*:mapper/common/*.xml}: outbox, audit log).
 * They are added to the MyBatis configuration directly instead of through a mapper scanner, so the service's own
 * {@code @Mapper} auto-scanning is left untouched. Beans for these mappers come from
 * {@link SqlSessionTemplate#getMapper(Class)} in the feature auto-configurations.
 */
@AutoConfiguration
@ConditionalOnClass({SqlSessionTemplate.class, ConfigurationCustomizer.class})
public class MarketingMybatisAutoConfiguration {

    static final String COMMON_MAPPERS = "classpath*:mapper/common/*.xml";

    @Bean
    public ConfigurationCustomizer marketingCommonMappers() {
        return MarketingMybatisAutoConfiguration::registerCommonMappers;
    }

    static void registerCommonMappers(Configuration configuration) {
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(COMMON_MAPPERS)) {
                String location = resource.getURL().toString();
                if (configuration.isResourceLoaded(location)) {
                    continue;
                }
                try (InputStream in = resource.getInputStream()) {
                    new XMLMapperBuilder(in, configuration, location, configuration.getSqlFragments()).parse();
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load marketing-common mappers", e);
        }
    }
}
