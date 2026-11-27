package com.example.marketing.common.id;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.common.time.BusinessClockAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class IdGeneratorAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    BusinessClockAutoConfiguration.class, IdGeneratorAutoConfiguration.class))
            .withPropertyValues("spring.application.name=test-service");

    @Test
    void usesFixedWorkerIdWhenConfigured() {
        runner.withPropertyValues("mkt.id.worker-id=7").run(context -> {
            assertThat(context).hasSingleBean(IdGenerator.class);
            assertThat(context.getBean(WorkerIdProvider.class)).isInstanceOf(FixedWorkerIdProvider.class);
            long id = context.getBean(IdGenerator.class).nextId();
            assertThat(SnowflakeIdGenerator.decode(id).workerId()).isEqualTo(7);
            assertThat(context).hasBean("idGeneratorHealthIndicator");
        });
    }

    @Test
    void failsFastWithoutWorkerIdOrRedis() {
        runner.run(context -> assertThat(context).hasFailed()
                .getFailure().rootCause().hasMessageContaining("mkt.id.worker-id"));
    }

    @Test
    void failsFastWithoutWorkerIdWhenRedisIsNotOnClasspath() {
        runner.withClassLoader(new FilteredClassLoader("org.springframework.data.redis"))
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("mkt.id.worker-id"));
    }

    @Test
    void fixedWorkerIdWorksWithoutRedisOnClasspath() {
        runner.withClassLoader(new FilteredClassLoader("org.springframework.data.redis"))
                .withPropertyValues("mkt.id.worker-id=3")
                .run(context -> assertThat(context).hasSingleBean(IdGenerator.class));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues("mkt.id.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(IdGenerator.class);
        });
    }
}
