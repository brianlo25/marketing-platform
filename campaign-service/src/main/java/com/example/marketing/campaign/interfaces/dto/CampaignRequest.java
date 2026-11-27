package com.example.marketing.campaign.interfaces.dto;

import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.model.MemberLevel;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.model.ValidityType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Create / full-replacement update of a draft (docs/design/03-api.md section 1.1). Only format is validated here;
 * completeness and business rules are checked on submit, so a draft may be saved incomplete.
 *
 * @param version required for updates (optimistic lock), ignored on create
 */
public record CampaignRequest(
        @NotBlank @Size(max = 100) String name,
        @Size(max = 1000) String description,
        @NotNull PlayType playType,
        Instant startAt,
        Instant endAt,
        @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal budgetAmount,
        @Valid Eligibility eligibility,
        @Valid Limits limits,
        @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9_-]+") String mutexGroup,
        @Size(max = 10) List<@NotNull @Valid Prize> prizes,
        @Min(0) Integer version) {

    public record Eligibility(MemberLevel minMemberLevel, Boolean newCustomerOnly, Long audienceId) {
    }

    public record Limits(@Min(1) Integer total, @Min(1) Integer daily) {
    }

    public record Prize(
            @NotBlank @Size(max = 100) String name,
            @Min(1) @Max(10_000) Integer probabilityBp,
            @Min(1) @Max(1_000_000_000) Integer stockTotal,
            @Valid Coupon coupon) {
    }

    public record Coupon(
            CouponType type,
            @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal faceValue,
            @DecimalMin(value = "0", inclusive = false) @DecimalMax(value = "100", inclusive = false)
            @Digits(integer = 3, fraction = 2) BigDecimal discountPercent,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal minSpend,
            @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal maxDiscount,
            @Valid Validity validity) {
    }

    /**
     * {@code {"type":"FIXED","from":…,"to":…}} or {@code {"type":"RELATIVE","days":7}}.
     */
    public record Validity(ValidityType type, Instant from, Instant to, @Min(1) @Max(365) Integer days) {
    }
}
