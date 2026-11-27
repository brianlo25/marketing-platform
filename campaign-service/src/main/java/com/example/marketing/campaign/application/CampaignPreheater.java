package com.example.marketing.campaign.application;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import com.example.marketing.campaign.domain.port.CampaignCache;
import com.example.marketing.campaign.domain.port.CampaignRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Loads approved campaigns into Redis and records the outcome (PRD CMP-008). A campaign can only start after a
 * successful preheat; failures leave it PUBLISHED, increment {@code mkt_preheat_failed_total} and are retried by
 * the lifecycle job.
 */
@Service
public class CampaignPreheater {

    private static final Logger log = LoggerFactory.getLogger(CampaignPreheater.class);

    private final CampaignRepository repository;
    private final CampaignCache cache;
    private final Clock clock;
    private final MeterRegistry meterRegistry;

    public CampaignPreheater(CampaignRepository repository, CampaignCache cache, Clock clock,
                             MeterRegistry meterRegistry) {
        this.repository = repository;
        this.cache = cache;
        this.clock = clock;
        this.meterRegistry = meterRegistry;
    }

    /**
     * Never throws for Redis failures; the result is persisted as {@code preheat_status}.
     *
     * @return whether the campaign is now preheated
     */
    public boolean preheat(Campaign campaign) {
        if (!campaign.isPreheatable()) {
            return false;
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        try {
            cache.preheat(campaign);
            repository.updatePreheatStatus(campaign.getId(), PreheatStatus.DONE, now, now);
            log.info("Campaign {} preheated", campaign.getId());
            return true;
        } catch (RuntimeException e) {
            log.error("Campaign {} preheat failed", campaign.getId(), e);
            meterRegistry.counter("mkt_preheat_failed_total", "campaign", campaign.getId().toString()).increment();
            try {
                repository.updatePreheatStatus(campaign.getId(), PreheatStatus.FAILED, campaign.getPreheatedAt(),
                        now);
            } catch (RuntimeException dbError) {
                log.warn("Cannot record preheat failure of campaign {}", campaign.getId(), dbError);
            }
            return false;
        }
    }
}
