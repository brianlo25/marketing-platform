package com.example.marketing.campaign.domain.port;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * System parameters from {@code campaign_setting} (docs/design/02-erd.md section 1.10). Absent keys use the
 * documented defaults.
 */
public interface CampaignSettings {

    String FREE_SHIPPING_COST = "free_shipping_cost";
    String PARTICIPATION_USER_QPS = "participation_user_qps";

    BigDecimal DEFAULT_FREE_SHIPPING_COST = new BigDecimal("60.00");
    int DEFAULT_PARTICIPATION_USER_QPS = 2;

    /**
     * Budget cost of a FREE_SHIPPING coupon (PRD 6.4.4, default NT$60).
     */
    BigDecimal freeShippingCost();

    /**
     * Participation requests per user, campaign and second (PRD CMP-401, default 2).
     */
    int participationUserQps();

    /**
     * @return the raw JSON value, if configured
     */
    Optional<String> raw(String key);

    /**
     * Stores a validated value.
     */
    void save(String key, String jsonValue, String updatedBy);
}
