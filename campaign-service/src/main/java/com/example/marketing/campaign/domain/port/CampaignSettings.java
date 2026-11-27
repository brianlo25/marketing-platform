package com.example.marketing.campaign.domain.port;

import java.math.BigDecimal;

/**
 * System parameters from {@code campaign_setting} (docs/design/02-erd.md section 1.10).
 */
public interface CampaignSettings {

    BigDecimal DEFAULT_FREE_SHIPPING_COST = new BigDecimal("60.00");

    /**
     * Budget cost of a FREE_SHIPPING coupon (PRD 6.4.4, default NT$60).
     */
    BigDecimal freeShippingCost();
}
