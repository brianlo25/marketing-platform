package com.example.marketing.common.outbox;

import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.trace.TracePropagation;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Clock;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Outbox writer and relay (ADR-0001). Enabled with {@code mkt.outbox.enabled=true}; the service must have the
 * {@code outbox_message} table, MyBatis and a RocketMQ producer ({@code rocketmq.name-server},
 * {@code rocketmq.producer.group}).
 */
@AutoConfiguration
@ConditionalOnClass({SqlSessionTemplate.class, RocketMQTemplate.class, Tracer.class})
@ConditionalOnProperty(prefix = "mkt.outbox", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxAutoConfiguration {

    @Bean
    public OutboxMapper outboxMapper(SqlSessionTemplate sqlSessionTemplate) {
        return sqlSessionTemplate.getMapper(OutboxMapper.class);
    }

    @Bean
    public TracePropagation tracePropagation(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        return new TracePropagation(tracer, propagator);
    }

    @Bean
    public OutboxSender outboxSender(RocketMQTemplate rocketMQTemplate, ObjectMapper objectMapper,
                                     OutboxProperties properties) {
        return new RocketMqOutboxSender(rocketMQTemplate.getProducer(), objectMapper, properties.sendTimeout());
    }

    @Bean
    public OutboxRelay outboxRelay(OutboxMapper outboxMapper, OutboxSender outboxSender, ObjectMapper objectMapper,
                                   Clock clock, OutboxProperties properties,
                                   ObjectProvider<MeterRegistry> meterRegistry) {
        return new OutboxRelay(outboxMapper, outboxSender, objectMapper, clock, properties,
                meterRegistry.getIfAvailable());
    }

    @Bean
    public OutboxWriter outboxWriter(OutboxMapper outboxMapper, OutboxRelay outboxRelay, IdGenerator idGenerator,
                                     ObjectMapper objectMapper, Clock clock, TracePropagation tracePropagation,
                                     OutboxProperties properties,
                                     @Value("${spring.application.name:unknown}") String applicationName) {
        return new OutboxWriter(outboxMapper, outboxRelay, idGenerator, objectMapper, clock,
                tracePropagation::currentHeaders, applicationName, properties);
    }
}
