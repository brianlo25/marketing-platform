package com.example.marketing.campaign.application.participation;

import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.participation.Participation;
import com.example.marketing.campaign.domain.participation.ReconcileReport;
import com.example.marketing.campaign.domain.participation.UserCoupon;
import com.example.marketing.campaign.domain.port.CampaignRepository;
import com.example.marketing.campaign.domain.port.ParticipationCache;
import com.example.marketing.campaign.domain.port.ParticipationRepository;
import com.example.marketing.campaign.domain.port.ParticipationRepository.ParticipationSearch;
import com.example.marketing.campaign.domain.port.ReconcileReportRepository;
import com.example.marketing.campaign.domain.port.UserCouponRepository;
import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.time.BusinessClock;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Participation, wallet and reconciliation queries for the app and admin APIs.
 */
@Service
public class ParticipationQueryService {

    public static final int MAX_CURSOR_SIZE = 100;

    private final CampaignRepository campaigns;
    private final ParticipationRepository participations;
    private final UserCouponRepository coupons;
    private final ReconcileReportRepository reports;
    private final ParticipationCache cache;
    private final Clock clock;

    public ParticipationQueryService(CampaignRepository campaigns, ParticipationRepository participations,
                                     UserCouponRepository coupons, ReconcileReportRepository reports,
                                     ParticipationCache cache, Clock clock) {
        this.campaigns = campaigns;
        this.participations = participations;
        this.coupons = coupons;
        this.reports = reports;
        this.cache = cache;
        this.clock = clock;
    }

    /**
     * Campaign info for the app (only published or later campaigns are visible).
     */
    public AppCampaignView appCampaign(long campaignId, long userId) {
        Campaign campaign = campaigns.findById(campaignId)
                .filter(c -> c.isPreheatable() || c.getStatus().isTerminal())
                .orElseThrow(() -> new BizException(CampaignErrorCode.CAMPAIGN_NOT_FOUND));
        Map<Long, Boolean> available = new java.util.LinkedHashMap<>();
        campaign.getPrizes().forEach(p -> available.put(p.getId(), cache.remainingStock(campaignId, p.getId()) > 0));
        int used = cache.userTotal(campaignId, userId);
        Integer remainingToday = null;
        if (campaign.getLimitDaily() != null) {
            int today = cache.userDaily(campaignId, userId, BusinessClock.bizDate(clock.instant()));
            remainingToday = Math.max(0, campaign.getLimitDaily() - today);
        }
        return new AppCampaignView(campaign, available, Math.max(0, campaign.getLimitTotal() - used),
                remainingToday);
    }

    public CursorPage<Participation> myParticipations(long userId, Long campaignId, Long cursor, Integer size) {
        int limit = cursorSize(size);
        List<Participation> items = participations.findByUser(userId, campaignId, cursor, limit + 1);
        return page(items, limit, Participation::id);
    }

    public CursorPage<UserCoupon> myCoupons(long userId, String status, Long cursor, Integer size) {
        int limit = cursorSize(size);
        List<UserCoupon> items = coupons.findByUser(userId, status == null ? UserCoupon.AVAILABLE : status,
                clock.instant(), cursor, limit + 1);
        return page(items, limit, UserCoupon::id);
    }

    public PageResult<Participation> campaignParticipations(ParticipationSearch search, PageQuery page) {
        int total = participations.count(search);
        return new PageResult<>(total == 0 ? List.of() : participations.search(search, page.offset(), page.size()),
                total, page.page(), page.size());
    }

    public PageResult<UserCoupon> coupons(Long userId, Long campaignId, String status, PageQuery page) {
        int total = coupons.count(userId, campaignId, status);
        return new PageResult<>(total == 0 ? List.of()
                : coupons.search(userId, campaignId, status, page.offset(), page.size()), total, page.page(),
                page.size());
    }

    public PageResult<ReconcileReport> reports(Long campaignId, String status, PageQuery page) {
        int total = reports.count(campaignId, status);
        return new PageResult<>(total == 0 ? List.of() : reports.search(campaignId, status, page.offset(),
                page.size()), total, page.page(), page.size());
    }

    public Instant now() {
        return clock.instant();
    }

    private static int cursorSize(Integer size) {
        return size == null || size < 1 ? 20 : Math.min(size, MAX_CURSOR_SIZE);
    }

    private static <T> CursorPage<T> page(List<T> items, int limit, java.util.function.ToLongFunction<T> id) {
        if (items.size() <= limit) {
            return new CursorPage<>(items, null);
        }
        List<T> pageItems = items.subList(0, limit);
        return new CursorPage<>(pageItems, Long.toString(id.applyAsLong(pageItems.get(limit - 1))));
    }

    /**
     * @param prizeAvailable prize id → whether stock remains (Redis)
     */
    public record AppCampaignView(Campaign campaign, Map<Long, Boolean> prizeAvailable, int remainingTotal,
                                  Integer remainingToday) {
    }
}
