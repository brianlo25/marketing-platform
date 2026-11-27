package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.model.CouponType;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code user_coupon}.
 */
@Getter
@Setter
public class UserCouponPO {

    private Long id;
    private Long userId;
    private Long campaignId;
    private Long prizeId;
    private Long participationId;
    private String couponName;
    private CouponType couponType;
    private BigDecimal faceValue;
    private BigDecimal discountPercent;
    private BigDecimal minSpend;
    private BigDecimal maxDiscount;
    private Instant validFrom;
    private Instant validTo;
    private String status;
    private Instant usedAt;
    private Long orderId;
    private boolean expiringNotified;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
