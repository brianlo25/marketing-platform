package com.example.marketing.campaign.domain.participation;

import com.example.marketing.campaign.domain.model.CouponType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Coupon stacking and redemption checks for a paid order (PRD 6.7, CMP-309):
 * <ol>
 *   <li>each coupon belongs to the buyer;</li>
 *   <li>each coupon is AVAILABLE and within its validity;</li>
 *   <li>at most one coupon of each type, and FIXED_AMOUNT and PERCENTAGE are mutually exclusive
 *       (FREE_SHIPPING stacks with anything);</li>
 *   <li>the order amount reaches every coupon's minimum spend.</li>
 * </ol>
 */
public final class RedemptionRules {

    private RedemptionRules() {
    }

    /**
     * @param coupons the coupons named by the order that exist (missing ids make {@code requested} larger)
     * @return the reason the redemption fails, or empty when all coupons can be used
     */
    public static Optional<FailReason> check(long userId, BigDecimal orderAmount, int requested,
                                             List<UserCoupon> coupons, Instant paidAt) {
        if (coupons.size() < requested) {
            return Optional.of(FailReason.COUPON_NOT_AVAILABLE);
        }
        for (UserCoupon coupon : coupons) {
            if (coupon.userId() != userId) {
                return Optional.of(FailReason.NOT_OWNER);
            }
        }
        for (UserCoupon coupon : coupons) {
            if (!UserCoupon.AVAILABLE.equals(coupon.status())) {
                return Optional.of(FailReason.COUPON_NOT_AVAILABLE);
            }
            if (paidAt.isBefore(coupon.validFrom()) || paidAt.isAfter(coupon.validTo())) {
                return Optional.of(FailReason.COUPON_EXPIRED);
            }
        }
        Set<CouponType> types = EnumSet.noneOf(CouponType.class);
        for (UserCoupon coupon : coupons) {
            if (!types.add(coupon.couponType())) {
                return Optional.of(FailReason.STACKING_VIOLATION);
            }
        }
        if (types.contains(CouponType.FIXED_AMOUNT) && types.contains(CouponType.PERCENTAGE)) {
            return Optional.of(FailReason.STACKING_VIOLATION);
        }
        for (UserCoupon coupon : coupons) {
            BigDecimal minSpend = coupon.minSpend() == null ? BigDecimal.ZERO : coupon.minSpend();
            if (orderAmount.compareTo(minSpend) < 0) {
                return Optional.of(FailReason.MIN_SPEND_NOT_MET);
            }
        }
        return Optional.empty();
    }

    public enum FailReason {
        STACKING_VIOLATION,
        MIN_SPEND_NOT_MET,
        COUPON_NOT_AVAILABLE,
        COUPON_EXPIRED,
        NOT_OWNER
    }
}
