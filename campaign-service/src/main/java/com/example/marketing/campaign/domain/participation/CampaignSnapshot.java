package com.example.marketing.campaign.domain.participation;

import com.example.marketing.campaign.domain.model.AudienceType;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.model.MemberLevel;
import com.example.marketing.campaign.domain.model.PlayType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The preheated campaign as the participation path sees it (Redis {@code meta}).
 *
 * @param limitDaily 0 = no daily limit
 */
public record CampaignSnapshot(long id, CampaignStatus status, PlayType playType, Instant startAt, Instant endAt,
                               int limitTotal, int limitDaily, boolean hasBudget, MemberLevel minMemberLevel,
                               boolean newCustomerOnly, Long audienceId, AudienceType audienceType,
                               Integer audienceVersion, Long audienceSnapshotId, String mutexGroup,
                               List<PrizeMeta> prizes) {

    public CampaignSnapshot {
        prizes = prizes == null ? List.of() : List.copyOf(prizes);
    }

    /**
     * Status and exact time window (PRD 6.1 rule 3: participation never waits for the scheduler).
     */
    public boolean isActive(Instant now) {
        boolean statusOk = status == CampaignStatus.RUNNING || status == CampaignStatus.PUBLISHED;
        return statusOk && !now.isBefore(startAt) && now.isBefore(endAt);
    }

    public boolean hasEligibilityRules() {
        return minMemberLevel != null || newCustomerOnly || audienceId != null;
    }

    public Optional<PrizeMeta> prize(long prizeId) {
        return prizes.stream().filter(p -> p.id() == prizeId).findFirst();
    }

    /**
     * @param unitCostCents budget cost of one coupon in cents
     */
    public record PrizeMeta(long id, String name, CouponType couponType, int probabilityBp, long unitCostCents) {
    }
}
