package com.example.marketing.campaign.application;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import com.example.marketing.campaign.domain.port.CampaignCache;
import com.example.marketing.campaign.domain.port.CampaignCache.PreheatBaseline;
import com.example.marketing.campaign.domain.port.CampaignRepository;
import com.example.marketing.campaign.domain.port.ParticipationCache;
import com.example.marketing.campaign.domain.port.ParticipationRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Loads approved campaigns into Redis and records the outcome (PRD CMP-008). A campaign can only start after a
 * successful preheat; failures leave it PUBLISHED, increment {@code mkt_preheat_failed_total} and are retried by
 * the lifecycle job.
 *
 * <p>A preheat of a campaign that already has participations (Redis lost its keys) rebuilds from the DB:
 * remaining stock and budget subtract what was issued, and per-user counts are loaded before the meta key, so
 * participation stays closed ({@code CAMPAIGN_NOT_ACTIVE}) until the rebuild is complete
 * (docs/design/01-architecture.md section 3.4).
 */
@Service
public class CampaignPreheater {

    /** Same retention as the other campaign keys (docs/design/05-redis-keys.md). */
    static final Duration RETENTION_AFTER_END = Duration.ofDays(7);
    private static final Logger log = LoggerFactory.getLogger(CampaignPreheater.class);

    private final CampaignRepository repository;
    private final ParticipationRepository participations;
    private final CampaignCache cache;
    private final ParticipationCache participationCache;
    private final Clock clock;
    private final MeterRegistry meterRegistry;

    public CampaignPreheater(CampaignRepository repository, ParticipationRepository participations,
                             CampaignCache cache, ParticipationCache participationCache, Clock clock,
                             MeterRegistry meterRegistry) {
        this.repository = repository;
        this.participations = participations;
        this.cache = cache;
        this.participationCache = participationCache;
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
            PreheatBaseline baseline = PreheatBaseline.EMPTY;
            if (campaign.getStatus() == CampaignStatus.RUNNING || campaign.getPreheatStatus() == PreheatStatus.DONE) {
                baseline = new PreheatBaseline(participations.countIssuedByPrize(campaign.getId()),
                        participations.sumCostCents(campaign.getId()));
                Map<Long, Integer> userTotals = participations.countByUser(campaign.getId());
                if (!userTotals.isEmpty()) {
                    participationCache.loadUserTotals(campaign.getId(), userTotals,
                            campaign.getEndAt().plus(RETENTION_AFTER_END));
                }
            }
            cache.preheat(campaign, baseline);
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
