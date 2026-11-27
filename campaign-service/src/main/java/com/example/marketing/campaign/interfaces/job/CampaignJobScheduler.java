package com.example.marketing.campaign.interfaces.job;

import com.example.marketing.campaign.application.CampaignLifecycleJob;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Triggers the scheduled jobs. Disabled with {@code mkt.campaign.jobs.enabled=false} (tests call the jobs
 * directly).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "mkt.campaign.jobs", name = "enabled", havingValue = "true", matchIfMissing = true)
public class CampaignJobScheduler {

    private final CampaignLifecycleJob lifecycleJob;

    public CampaignJobScheduler(CampaignLifecycleJob lifecycleJob) {
        this.lifecycleJob = lifecycleJob;
    }

    @Scheduled(fixedDelayString = "${mkt.campaign.jobs.lifecycle-interval:60s}",
            initialDelayString = "${mkt.campaign.jobs.initial-delay:10s}")
    public void lifecycle() {
        lifecycleJob.runOnce();
    }
}
