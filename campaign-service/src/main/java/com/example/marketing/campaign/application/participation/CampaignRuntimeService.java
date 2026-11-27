package com.example.marketing.campaign.application.participation;

import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.port.CampaignRepository;
import com.example.marketing.campaign.domain.port.ParticipationCache;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.security.AdminPrincipal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Adjustments of a RUNNING campaign (PRD CMP-011, CMP-012, 6.1 "可編輯範圍").
 *
 * <p>Stock increase updates Redis first, then the DB: if the DB write fails afterwards, the Redis increase is taken
 * back; if even that fails, reconciliation sees "Redis issued less than expected" and lowers Redis again. Doing it
 * the other way round could leave the increase stuck as undersold, since reconciliation never raises Redis.
 */
@Service
public class CampaignRuntimeService {

    private static final Duration RETENTION_AFTER_END = Duration.ofDays(7);
    private static final Logger log = LoggerFactory.getLogger(CampaignRuntimeService.class);

    private final CampaignRepository campaigns;
    private final ParticipationCache cache;
    private final AuditLogWriter auditLog;
    private final TransactionTemplate tx;
    private final Clock clock;

    public CampaignRuntimeService(CampaignRepository campaigns, ParticipationCache cache, AuditLogWriter auditLog,
                                  TransactionTemplate tx, Clock clock) {
        this.campaigns = campaigns;
        this.cache = cache;
        this.auditLog = auditLog;
        this.tx = tx;
        this.clock = clock;
    }

    public Campaign increaseStock(AdminPrincipal admin, long campaignId, long prizeId, int delta,
                                  int expectedVersion) {
        if (delta <= 0) {
            throw new BizException(CampaignErrorCode.STOCK_DECREASE_NOT_ALLOWED);
        }
        Campaign campaign = requireRunning(campaignId, expectedVersion);
        Prize prize = campaign.getPrizes().stream().filter(p -> p.getId() == prizeId).findFirst()
                .orElseThrow(() -> new BizException(CommonErrorCode.NOT_FOUND, "Prize " + prizeId + " not found"));
        Instant now = now();
        boolean redisIncreased = cache.increaseStock(campaignId, prizeId, delta) >= 0;
        try {
            tx.executeWithoutResult(status -> {
                if (!campaigns.increaseStock(campaignId, prizeId, delta, expectedVersion, now)) {
                    throw conflict(campaignId);
                }
                auditLog.write(admin, "CAMPAIGN_STOCK_INCREASE", "CAMPAIGN", Long.toString(campaignId),
                        detail("prizeId", prizeId, "from", prize.getStockTotal(), "delta", delta));
            });
        } catch (RuntimeException e) {
            if (redisIncreased) {
                try {
                    cache.decreaseStock(campaignId, prizeId, delta);
                } catch (RuntimeException undo) {
                    log.error("Cannot take back stock increase of prize {}; reconciliation will correct it",
                            prizeId, undo);
                }
            }
            throw e;
        }
        return load(campaignId);
    }

    public Campaign extend(AdminPrincipal admin, long campaignId, Instant endAt, int expectedVersion) {
        Campaign campaign = requireRunning(campaignId, expectedVersion);
        Instant newEnd = endAt.truncatedTo(ChronoUnit.MILLIS);
        if (!newEnd.isAfter(campaign.getEndAt())) {
            throw new BizException(CampaignErrorCode.END_TIME_SHORTEN_NOT_ALLOWED);
        }
        Instant now = now();
        tx.executeWithoutResult(status -> {
            if (!campaigns.extendEnd(campaignId, newEnd, expectedVersion, now)) {
                throw conflict(campaignId);
            }
            auditLog.write(admin, "CAMPAIGN_EXTEND", "CAMPAIGN", Long.toString(campaignId),
                    detail("from", campaign.getEndAt(), "to", newEnd));
        });
        // after commit; participation keeps rejecting at the old end time until this succeeds (never too late)
        try {
            cache.extend(campaignId, campaign.getPrizes().stream().map(Prize::getId).toList(), newEnd,
                    newEnd.plus(RETENTION_AFTER_END));
        } catch (RuntimeException e) {
            log.error("Cannot extend Redis keys of campaign {}; re-run the preheat", campaignId, e);
        }
        return load(campaignId);
    }

    private Campaign requireRunning(long campaignId, int expectedVersion) {
        Campaign campaign = load(campaignId);
        if (campaign.getStatus() != CampaignStatus.RUNNING) {
            throw new BizException(CampaignErrorCode.CAMPAIGN_STATUS_INVALID,
                    "Only RUNNING campaigns can be adjusted; current status is " + campaign.getStatus());
        }
        if (campaign.getVersion() != expectedVersion) {
            throw conflict(campaignId);
        }
        return campaign;
    }

    private Campaign load(long id) {
        return campaigns.findById(id).orElseThrow(() -> new BizException(CampaignErrorCode.CAMPAIGN_NOT_FOUND));
    }

    private static BizException conflict(long id) {
        return new BizException(CommonErrorCode.VERSION_CONFLICT, "Campaign " + id + " has been modified");
    }

    private static Map<String, Object> detail(Object... kv) {
        Map<String, Object> detail = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            detail.put(kv[i].toString(), kv[i + 1]);
        }
        return detail;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
