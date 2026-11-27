package com.example.marketing.common.mq;

import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.outbox.OutboxMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Clock;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Consumer support with the application DLQ table and the DLQ admin API (ADR-0005). Enabled with
 * {@code mkt.dlq.enabled=true}; requires MyBatis, RocketMQ and the {@code mq_dead_letter} /
 * {@code mq_consume_record} / {@code outbox_message} tables.
 */
@AutoConfiguration
@ConditionalOnClass({SqlSessionTemplate.class, RocketMQTemplate.class, Tracer.class})
@ConditionalOnProperty(prefix = "mkt.dlq", name = "enabled", havingValue = "true")
public class MqConsumerAutoConfiguration {

    @Bean
    public DeadLetterMapper deadLetterMapper(SqlSessionTemplate sqlSessionTemplate) {
        return sqlSessionTemplate.getMapper(DeadLetterMapper.class);
    }

    @Bean
    public MqConsumerSupport mqConsumerSupport(ObjectMapper objectMapper, DeadLetterMapper deadLetterMapper,
                                               IdGenerator idGenerator, Clock clock, MeterRegistry meterRegistry,
                                               ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        return new MqConsumerSupport(objectMapper, deadLetterMapper, idGenerator, clock, meterRegistry, tracer,
                propagator);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class DeadLetterWebConfiguration {

        @Bean
        public DeadLetterController deadLetterController(DeadLetterMapper deadLetterMapper,
                                                         SqlSessionTemplate sqlSessionTemplate,
                                                         RocketMQTemplate rocketMQTemplate, Clock clock) {
            return new DeadLetterController(deadLetterMapper, sqlSessionTemplate.getMapper(OutboxMapper.class),
                    rocketMQTemplate.getProducer(), clock);
        }
    }
}
