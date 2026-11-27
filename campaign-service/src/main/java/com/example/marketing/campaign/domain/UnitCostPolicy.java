package com.example.marketing.campaign.domain;

import com.example.marketing.campaign.domain.model.Prize;
import java.math.BigDecimal;

/**
 * Budget cost of one issued coupon (PRD 6.4.4): face value for {@code FIXED_AMOUNT}, the discount cap for
 * {@code PERCENTAGE}, and the configured shipping cost cap for {@code FREE_SHIPPING}. Budget is consumed when a
 * coupon is issued, not when it is redeemed.
 */
public final class UnitCostPolicy {

    private UnitCostPolicy() {
    }

    /**
     * @return the cost, or {@code null} when the prize lacks the field the cost is based on
     */
    public static BigDecimal unitCost(Prize prize, BigDecimal freeShippingCost) {
        if (prize.getCouponType() == null) {
            return null;
        }
        return switch (prize.getCouponType()) {
            case FIXED_AMOUNT -> prize.getFaceValue();
            case PERCENTAGE -> prize.getMaxDiscount();
            case FREE_SHIPPING -> freeShippingCost;
        };
    }
}
