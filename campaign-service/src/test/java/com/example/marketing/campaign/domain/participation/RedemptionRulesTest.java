package com.example.marketing.campaign.domain.participation;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.participation.RedemptionRules.FailReason;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Coupon stacking and redemption rules (PRD 6.7).
 */
class RedemptionRulesTest {

    private static final Instant PAID = Instant.parse("2026-11-28T04:00:00Z");
    private static final long USER = 7L;

    @Test
    void validCombinationsAreAccepted() {
        assertThat(RedemptionRules.check(USER, amount("500"), 2,
                List.of(coupon(1, CouponType.FIXED_AMOUNT, "300"), coupon(2, CouponType.FREE_SHIPPING, "0")), PAID))
                .as("free shipping stacks").isEmpty();
        assertThat(RedemptionRules.check(USER, amount("300"), 1, List.of(coupon(1, CouponType.PERCENTAGE, "300")),
                PAID)).as("minimum spend reached exactly").isEmpty();
    }

    @Test
    void violationsAreReported() {
        assertThat(RedemptionRules.check(USER, amount("999"), 2,
                List.of(coupon(1, CouponType.FIXED_AMOUNT, "0"), coupon(2, CouponType.PERCENTAGE, "0")), PAID))
                .contains(FailReason.STACKING_VIOLATION);
        assertThat(RedemptionRules.check(USER, amount("999"), 2,
                List.of(coupon(1, CouponType.FREE_SHIPPING, "0"), coupon(2, CouponType.FREE_SHIPPING, "0")), PAID))
                .as("one coupon per type").contains(FailReason.STACKING_VIOLATION);
        assertThat(RedemptionRules.check(USER, amount("299.99"), 1, List.of(coupon(1, CouponType.FIXED_AMOUNT,
                "300")), PAID)).contains(FailReason.MIN_SPEND_NOT_MET);
        assertThat(RedemptionRules.check(USER, amount("999"), 2, List.of(coupon(1, CouponType.FIXED_AMOUNT, "0")),
                PAID)).as("an unknown coupon id").contains(FailReason.COUPON_NOT_AVAILABLE);
        UserCoupon used = withStatus(coupon(1, CouponType.FIXED_AMOUNT, "0"), UserCoupon.USED);
        assertThat(RedemptionRules.check(USER, amount("999"), 1, List.of(used), PAID))
                .contains(FailReason.COUPON_NOT_AVAILABLE);
        assertThat(RedemptionRules.check(USER, amount("999"), 1, List.of(coupon(1, CouponType.FIXED_AMOUNT, "0")),
                PAID.plusSeconds(86_400 * 30L))).contains(FailReason.COUPON_EXPIRED);
        assertThat(RedemptionRules.check(USER + 1, amount("999"), 1, List.of(coupon(1, CouponType.FIXED_AMOUNT,
                "0")), PAID)).contains(FailReason.NOT_OWNER);
    }

    private static BigDecimal amount(String value) {
        return new BigDecimal(value);
    }

    private static UserCoupon coupon(long id, CouponType type, String minSpend) {
        return new UserCoupon(id, USER, 1L, 2L, 3L, "券", type, new BigDecimal("100"), null, new BigDecimal(minSpend),
                null, PAID.minusSeconds(3600), PAID.plusSeconds(86_400), UserCoupon.AVAILABLE, null, null,
                PAID.minusSeconds(3600));
    }

    private static UserCoupon withStatus(UserCoupon c, String status) {
        return new UserCoupon(c.id(), c.userId(), c.campaignId(), c.prizeId(), c.participationId(), c.couponName(),
                c.couponType(), c.faceValue(), c.discountPercent(), c.minSpend(), c.maxDiscount(), c.validFrom(),
                c.validTo(), status, c.usedAt(), c.orderId(), c.createdAt());
    }
}
