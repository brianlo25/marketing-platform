package com.example.marketing.common.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * {@link AdminIdempotency} for servlet services with Redis.
 */
@AutoConfiguration(after = RedisAutoConfiguration.class)
@ConditionalOnClass(StringRedisTemplate.class)
@ConditionalOnBean(StringRedisTemplate.class)
public class AdminIdempotencyAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AdminIdempotency adminIdempotency(StringRedisTemplate redis, ObjectMapper objectMapper,
                                             @Value("${spring.application.name:unknown}") String applicationName) {
        return new AdminIdempotency(redis, objectMapper, serviceKey(applicationName));
    }

    /**
     * {@code campaign-service} → {@code campaign}.
     */
    static String serviceKey(String applicationName) {
        return applicationName.endsWith("-service")
                ? applicationName.substring(0, applicationName.length() - "-service".length())
                : applicationName;
    }
}
