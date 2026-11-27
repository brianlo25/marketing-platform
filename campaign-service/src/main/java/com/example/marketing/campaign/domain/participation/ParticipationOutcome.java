package com.example.marketing.campaign.domain.participation;

import com.example.marketing.campaign.domain.model.CouponType;

/**
 * Result returned to the user and kept for {@code Idempotency-Key} replays (docs/design/03-api.md section 1.3).
 *
 * @param result         {@code WIN} or {@code MISS}
 * @param prize          {@code null} for MISS
 * @param remainingToday {@code null} when there is no daily limit
 * @param rewardStatus   {@code PENDING} (coupon is granted asynchronously) or {@code NONE}
 */
public record ParticipationOutcome(Long participationId, String result, PrizeView prize, int remainingTotal,
                                   Integer remainingToday, String rewardStatus) {

    public record PrizeView(Long prizeId, String name, CouponType couponType) {
    }
}
