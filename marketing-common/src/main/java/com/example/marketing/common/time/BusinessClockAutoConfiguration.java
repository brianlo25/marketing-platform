package com.example.marketing.common.time;

import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Provides a UTC {@link Clock} and the {@link BusinessClock}; tests may override the {@code Clock} bean.
 */
@AutoConfiguration
public class BusinessClockAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    public BusinessClock businessClock(Clock clock) {
        return new BusinessClock(clock);
    }
}
