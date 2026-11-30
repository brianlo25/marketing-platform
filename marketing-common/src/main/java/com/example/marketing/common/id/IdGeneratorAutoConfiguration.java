package com.example.marketing.common.id;

import com.example.marketing.common.time.BusinessClockAutoConfiguration;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.NoneNestedConditions;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

/**
 * Creates the {@link IdGenerator} (ADR-0004, ADR-0012). The worker ID comes from {@code mkt.id.worker-id} when
 * set, otherwise from a lease in the service's own database ({@code id_worker_lease}). Services without MyBatis
 * must set a fixed worker ID; the gateway disables the generator with {@code mkt.id.enabled=false}.
 *
 * <p>Each strategy lives in its own configuration class so that MyBatis types are only touched when MyBatis is on
 * the classpath.
 */
@AutoConfiguration(after = BusinessClockAutoConfiguration.class,
        afterName = "org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration")
@ConditionalOnProperty(prefix = "mkt.id", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(IdGeneratorProperties.class)
public class IdGeneratorAutoConfiguration {

    static final String MISSING_WORKER_ID =
            "Snowflake worker id needs either mkt.id.worker-id or a database with MyBatis (ADR-0012)";

    @Bean
    @ConditionalOnMissingBean
    public IdGenerator idGenerator(WorkerIdProvider workerIdProvider) {
        return new SnowflakeIdGenerator(workerIdProvider);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "mkt.id", name = "worker-id")
    static class FixedWorkerIdConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public WorkerIdProvider workerIdProvider(IdGeneratorProperties properties) {
            return new FixedWorkerIdProvider(properties.workerId());
        }
    }

    /**
     * A lease provider is a {@code SmartLifecycle}: the context acquires the lease once all singletons exist (after
     * Flyway has created {@code id_worker_lease}) and releases it on shutdown (see {@link LeaseWorkerIdProvider}).
     */
    @Configuration(proxyBeanMethods = false)
    @Conditional(WorkerIdPropertyAbsent.class)
    @ConditionalOnClass(name = "org.mybatis.spring.SqlSessionTemplate")
    static class DatabaseLeaseWorkerIdConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public WorkerIdProvider workerIdProvider(
                IdGeneratorProperties properties,
                ObjectProvider<org.mybatis.spring.SqlSessionTemplate> sqlSessionTemplate,
                Clock clock,
                @Value("${spring.application.name}") String service) {
            org.mybatis.spring.SqlSessionTemplate template = sqlSessionTemplate.getIfAvailable();
            if (template == null) {
                throw new IllegalStateException(MISSING_WORKER_ID);
            }
            WorkerLeaseStore store = new MyBatisWorkerLeaseStore(template.getMapper(WorkerLeaseMapper.class));
            return new LeaseWorkerIdProvider(store, service, ownerName(),
                    properties.leaseTtl(), properties.renewInterval(), properties.maxStaleness(), clock);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Conditional(WorkerIdPropertyAbsent.class)
    @ConditionalOnMissingClass("org.mybatis.spring.SqlSessionTemplate")
    static class MissingWorkerIdConfiguration {

        @Bean
        public WorkerIdProvider workerIdProvider() {
            throw new IllegalStateException(MISSING_WORKER_ID);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(HealthIndicator.class)
    static class HealthConfiguration {

        /**
         * Health component {@code idGenerator}; part of the readiness group so an instance that lost its lease
         * stops receiving traffic.
         */
        @Bean
        @ConditionalOnMissingBean(name = "idGeneratorHealthIndicator")
        public HealthIndicator idGeneratorHealthIndicator(WorkerIdProvider provider) {
            return () -> {
                try {
                    return Health.up().withDetail("workerId", provider.workerId()).build();
                } catch (IllegalStateException ex) {
                    return Health.down().withDetail("reason", ex.getMessage()).build();
                }
            };
        }
    }

    /**
     * Matches when {@code mkt.id.worker-id} is not set.
     */
    static class WorkerIdPropertyAbsent extends NoneNestedConditions {

        WorkerIdPropertyAbsent() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnProperty(prefix = "mkt.id", name = "worker-id")
        static class WorkerIdPropertyPresent {
        }
    }

    static String ownerName() {
        String host = System.getenv("HOSTNAME");
        if (host == null || host.isBlank()) {
            try {
                host = InetAddress.getLocalHost().getHostName();
            } catch (UnknownHostException ex) {
                host = "unknown";
            }
        }
        return host + ":" + UUID.randomUUID().toString().substring(0, 8);
    }
}
