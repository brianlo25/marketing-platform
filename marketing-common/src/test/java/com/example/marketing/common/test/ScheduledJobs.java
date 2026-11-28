package com.example.marketing.common.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.beans.Introspector;
import java.lang.reflect.Constructor;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;

/**
 * Starts a job scheduler configuration the way production does — with Spring Boot's task scheduling and its
 * dependencies (mocked) under their component-scan bean names — so that Spring parses every {@code @Scheduled}
 * value and bean-name clashes with Boot's {@code taskScheduler} show up. Integration tests turn the schedulers off
 * and call the jobs directly, so they see neither (Spring 6.1 accepts milliseconds or ISO-8601 such as
 * {@code PT10S}, not {@code 10s}).
 */
public final class ScheduledJobs {

    private ScheduledJobs() {
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void assertStarts(Class<?> scheduler) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(scheduler);
        Constructor<?>[] constructors = scheduler.getDeclaredConstructors();
        assertThat(constructors).as("one constructor").hasSize(1);
        for (Class<?> type : constructors[0].getParameterTypes()) {
            runner = runner.withBean(beanName(type), (Class) type, () -> Mockito.mock(type));
        }
        runner.run(context -> assertThat(context).as("the schedules parse and the beans do not clash")
                .hasNotFailed());
    }

    /** The name component scanning gives the class. */
    static String beanName(Class<?> type) {
        Component component = AnnotatedElementUtils.findMergedAnnotation(type, Component.class);
        if (component != null && !component.value().isBlank()) {
            return component.value();
        }
        return Introspector.decapitalize(type.getSimpleName());
    }
}
