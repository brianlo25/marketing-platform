package com.example.marketing.campaign.domain.participation;

import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.model.Prize;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * A coupon in a user's wallet (docs/design/02-erd.md section 1.5). The spec is copied from the prize when issued.
 *
 * @param status {@code AVAILABLE}, {@code USED}, {@code EXPIRED}, {@code REVOKED}
 */
public record UserCoupon(long id, long userId, long campaignId, long prizeId, long participationId,
                         String couponName, CouponType couponType, BigDecimal faceValue, BigDecimal discountPercent,
                         BigDecimal minSpend, BigDecimal maxDiscount, Instant validFrom, Instant validTo,
                         String status, Instant usedAt, Long orderId, Instant createdAt) {

    public static final String AVAILABLE = "AVAILABLE";
    public static final String USED = "USED";
    public static final String EXPIRED = "EXPIRED";

    public static UserCoupon issue(long id, Participation participation, Prize prize,
                                   CouponValidityPolicy.Validity validity, Instant now) {
        return new UserCoupon(id, participation.userId(), participation.campaignId(), prize.getId(),
                participation.id(), prize.getName(), prize.getCouponType(), prize.getFaceValue(),
                prize.getDiscountPercent(), prize.getMinSpend(), prize.getMaxDiscount(), validity.from(),
                validity.to(), AVAILABLE, null, null, now);
    }

    /**
     * Status as of {@code now}: an AVAILABLE coupon past its end is reported as EXPIRED before the hourly job
     * updates it (PRD 6.6 rule 3).
     */
    public String effectiveStatus(Instant now) {
        return AVAILABLE.equals(status) && now.isAfter(validTo) ? EXPIRED : status;
    }
}
