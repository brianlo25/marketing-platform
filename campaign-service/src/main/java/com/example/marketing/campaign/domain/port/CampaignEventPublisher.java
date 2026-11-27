package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.model.StatusChange;
import com.example.marketing.campaign.domain.participation.Participation;

/**
 * Publishes campaign events. Implementations write to the outbox, so calls must be inside the DB transaction that
 * persists the change (ADR-0001).
 */
public interface CampaignEventPublisher {

    void statusChanged(StatusChange change);

    /**
     * {@code MKT_REWARD_GRANT} for a WIN participation (docs/design/01-architecture.md section 3.3).
     */
    void rewardGrant(Participation participation);

    /** {@code MKT_COUPON_EXPIRING} (PRD CMP-308). */
    void couponExpiring(com.example.marketing.campaign.domain.participation.UserCoupon coupon);

    /** {@code MKT_COUPON_REDEEMED} (PRD CMP-309). */
    void couponRedeemed(com.example.marketing.campaign.domain.participation.UserCoupon coupon, long orderId,
                        java.time.Instant at);
}
