package com.example.marketing.audience.infrastructure.config;

import com.example.marketing.audience.domain.rule.RawRuleNode;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Rule trees in API responses leave out absent fields, matching the documented format
 * (docs/design/03-api.md section 2.3). Kept out of the domain record, which has no Jackson annotations.
 */
@Configuration(proxyBeanMethods = false)
public class RuleTreeJsonConfiguration {

    @Bean
    Jackson2ObjectMapperBuilderCustomizer ruleTreeNonNull() {
        return builder -> builder.mixIn(RawRuleNode.class, NonNullMixin.class);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    abstract static class NonNullMixin {
    }
}
