package com.example.marketing.campaign.application;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.participation.UserCoupon;
import com.example.marketing.campaign.domain.port.ParticipationRepository;
import com.example.marketing.campaign.domain.port.UserCouponRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Campaign results (PRD CMP-310; docs/design/03-api.md section 1.1): participation, issued and redeemed coupons,
 * budget and stock, from the persisted participations and coupons.
 */
@Service
public class CampaignStatsService {

    private final CampaignQueryService campaigns;
    private final ParticipationRepository participations;
    private final UserCouponRepository coupons;
    private final Clock clock;

    public CampaignStatsService(CampaignQueryService campaigns, ParticipationRepository participations,
                                UserCouponRepository coupons, Clock clock) {
        this.campaigns = campaigns;
        this.participations = participations;
        this.coupons = coupons;
        this.clock = clock;
    }

    public Stats stats(long campaignId) {
        Campaign campaign = campaigns.get(campaignId);
        long[] summary = participations.countSummary(campaignId);
        Map<Long, Long> issuedByPrize = participations.countIssuedByPrize(campaignId);
        Map<Long, Map<String, Long>> couponsByPrize = coupons.countByPrizeAndStatus(campaignId);
        List<PrizeStats> prizes = new ArrayList<>();
        long issued = 0;
        long redeemed = 0;
        for (Prize prize : campaign.getPrizes()) {
            long prizeIssued = issuedByPrize.getOrDefault(prize.getId(), 0L);
            long prizeRedeemed = couponsByPrize.getOrDefault(prize.getId(), Map.of())
                    .getOrDefault(UserCoupon.USED, 0L);
            Integer stock = prize.getStockTotal();
            prizes.add(new PrizeStats(prize.getId(), prize.getName(), stock, prizeIssued,
                    stock == null ? null : Math.max(0, stock - prizeIssued), prizeRedeemed));
            issued += prizeIssued;
            redeemed += prizeRedeemed;
        }
        BigDecimal used = BigDecimal.valueOf(participations.sumCostCents(campaignId), 2);
        BigDecimal budget = campaign.getBudgetAmount();
        return new Stats(campaignId, summary[0], summary[1], summary[2], issued, redeemed, rate(redeemed, issued),
                used, budget == null ? null : budget.subtract(used).max(BigDecimal.ZERO), prizes, clock.instant());
    }

    private static BigDecimal rate(long numerator, long denominator) {
        return denominator == 0 ? BigDecimal.ZERO.setScale(4)
                : BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator), 4, RoundingMode.HALF_UP);
    }

    /**
     * @param budgetRemaining {@code null} when the campaign has no budget
     */
    public record Stats(Long campaignId, long participantCount, long participationCount, long winCount,
                        long issuedCount, long redeemedCount, BigDecimal redemptionRate, BigDecimal budgetUsed,
                        BigDecimal budgetRemaining, List<PrizeStats> prizes, Instant asOf) {
    }

    /**
     * @param remaining {@code null} for prizes without a stock (e.g. the lottery miss)
     */
    public record PrizeStats(Long prizeId, String name, Integer stockTotal, long issued, Long remaining,
                             long redeemed) {
    }
}
