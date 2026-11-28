package com.example.marketing.reach.interfaces.job;

import com.example.marketing.reach.application.RetryService;
import com.example.marketing.reach.application.TaskScheduler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Triggers the reach jobs (ADR-0003); each takes its own distributed lock. Disabled with
 * {@code mkt.reach.jobs.enabled=false} (tests call them directly).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "mkt.reach.jobs", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ReachJobScheduler {

    private final TaskScheduler taskScheduler;
    private final RetryService retries;

    public ReachJobScheduler(TaskScheduler taskScheduler, RetryService retries) {
        this.taskScheduler = taskScheduler;
        this.retries = retries;
    }

    @Scheduled(fixedDelayString = "${mkt.reach.jobs.task-interval:PT10S}",
            initialDelayString = "${mkt.reach.jobs.initial-delay:PT10S}")
    public void tasks() {
        taskScheduler.runOnce();
    }

    @Scheduled(fixedDelayString = "${mkt.reach.jobs.retry-compensation-interval:PT60S}",
            initialDelayString = "${mkt.reach.jobs.initial-delay:PT10S}")
    public void retryCompensation() {
        retries.compensate();
    }

    @Scheduled(fixedDelayString = "${mkt.reach.jobs.deferred-compensation-interval:PT60S}",
            initialDelayString = "${mkt.reach.jobs.initial-delay:PT10S}")
    public void deferredCompensation() {
        retries.compensateDeferred();
    }
}
