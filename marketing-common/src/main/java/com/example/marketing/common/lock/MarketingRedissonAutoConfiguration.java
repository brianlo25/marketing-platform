package com.example.marketing.common.lock;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisConnectionDetails;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.context.annotation.Bean;

/**
 * Redisson client for distributed locks and rate limiters, built from the same connection settings as Spring Data
 * Redis ({@link RedisConnectionDetails}, so Testcontainers service connections work too). Spring Data Redis keeps
 * Lettuce; only services that put {@code org.redisson:redisson} on the classpath get this client.
 */
@AutoConfiguration(after = RedisAutoConfiguration.class)
@ConditionalOnClass(RedissonClient.class)
@ConditionalOnBean(RedisConnectionDetails.class)
public class MarketingRedissonAutoConfiguration {

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean
    public RedissonClient redissonClient(RedisConnectionDetails connection, RedisProperties properties) {
        RedisConnectionDetails.Standalone standalone = connection.getStandalone();
        if (connection.getCluster() != null || connection.getSentinel() != null || standalone == null) {
            throw new IllegalStateException("Only a standalone Redis is supported for Redisson");
        }
        String scheme = properties.getSsl().isEnabled() ? "rediss://" : "redis://";
        Config config = new Config();
        SingleServerConfig server = config.useSingleServer()
                .setAddress(scheme + standalone.getHost() + ":" + standalone.getPort())
                .setDatabase(standalone.getDatabase())
                .setConnectionMinimumIdleSize(1)
                .setConnectionPoolSize(8);
        if (properties.getTimeout() != null) {
            server.setTimeout((int) properties.getTimeout().toMillis());
        }
        if (connection.getUsername() != null) {
            server.setUsername(connection.getUsername());
        }
        if (connection.getPassword() != null && !connection.getPassword().isEmpty()) {
            server.setPassword(connection.getPassword());
        }
        return Redisson.create(config);
    }

    @Bean
    @ConditionalOnMissingBean
    public JobLock jobLock(RedissonClient redissonClient) {
        return new RedissonJobLock(redissonClient);
    }
}
