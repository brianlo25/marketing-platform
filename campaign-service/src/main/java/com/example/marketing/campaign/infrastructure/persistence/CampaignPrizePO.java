package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.model.ValidityType;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code campaign_prize}.
 */
@Getter
@Setter
public class CampaignPrizePO {

    private Long id;
    private Long campaignId;
    private String name;
    private int sortNo;
    private Integer probabilityBp;
    private Integer stockTotal;
    private int issuedCount;
    private CouponType couponType;
    private BigDecimal faceValue;
    private BigDecimal discountPercent;
    private BigDecimal minSpend;
    private BigDecimal maxDiscount;
    private BigDecimal unitCost;
    private ValidityType validType;
    private Instant validFrom;
    private Instant validTo;
    private Integer validDays;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
