package com.example.marketing.campaign.application;

import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.port.CampaignCache;
import com.example.marketing.campaign.domain.port.CampaignRepository;
import com.example.marketing.campaign.domain.port.CampaignRepository.StatusLogEntry;
import com.example.marketing.campaign.domain.port.CampaignSearch;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.error.BizException;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Campaign queries for the admin API and other services.
 */
@Service
public class CampaignQueryService {

    private static final Logger log = LoggerFactory.getLogger(CampaignQueryService.class);

    private final CampaignRepository repository;
    private final CampaignCache cache;

    public CampaignQueryService(CampaignRepository repository, CampaignCache cache) {
        this.repository = repository;
        this.cache = cache;
    }

    public Campaign get(long id) {
        return repository.findById(id).orElseThrow(() -> new BizException(CampaignErrorCode.CAMPAIGN_NOT_FOUND));
    }

    /**
     * Campaign plus real-time remaining stock from Redis (only for preheated campaigns).
     */
    public CampaignDetail detail(long id) {
        Campaign campaign = get(id);
        Map<Long, Long> remaining = Map.of();
        if (campaign.isPreheatable() || campaign.getStatus().isTerminal()) {
            try {
                remaining = cache.remainingStock(campaign);
            } catch (RuntimeException e) {
                // the detail page must still work when Redis is unavailable
                log.warn("Cannot read remaining stock of campaign {}", id, e);
            }
        }
        return new CampaignDetail(campaign, remaining);
    }

    public PageResult<Campaign> search(CampaignSearch search, PageQuery page) {
        CampaignRepository.CampaignPage result = repository.search(search, page.offset(), page.size());
        return new PageResult<>(result.items(), result.total(), page.page(), page.size());
    }

    public List<StatusLogEntry> statusLogs(long id) {
        get(id);
        return repository.findStatusLogs(id);
    }

    /**
     * @param remainingStock prize id → remaining stock in Redis; empty when not preheated
     */
    public record CampaignDetail(Campaign campaign, Map<Long, Long> remainingStock) {
    }
}
