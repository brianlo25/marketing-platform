package com.example.marketing.common.json;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

/**
 * Registers {@link MarketingJacksonModule} on the Spring Boot managed {@code ObjectMapper}.
 */
@AutoConfiguration(before = JacksonAutoConfiguration.class)
@ConditionalOnClass(Jackson2ObjectMapperBuilder.class)
public class MarketingJacksonAutoConfiguration {

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer marketingJacksonCustomizer() {
        return builder -> builder.modulesToInstall(modules -> modules.add(new MarketingJacksonModule()));
    }
}
