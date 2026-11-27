package com.example.marketing.campaign.interfaces.dto;

import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.participation.BlacklistEntry.BlacklistType;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Request / response records of the participation, wallet, blacklist and settings APIs
 * (docs/design/03-api.md sections 1.1-1.3).
 */
public final class ParticipationDtos {

    private ParticipationDtos() {
    }

    /**
     * App view of a campaign plus the caller's remaining participations.
     *
     * @param remainingToday {@code null} when there is no daily limit
     */
    public record AppCampaignResponse(Long id, String name, String description, PlayType playType,
                                      CampaignStatus status, Instant startAt, Instant endAt, List<AppPrize> prizes,
                                      int remainingTotal, Integer remainingToday) {
    }

    /**
     * @param available whether stock remains
     */
    public record AppPrize(Long prizeId, String name, CouponType couponType, Integer probabilityBp,
                           boolean available) {
    }

    public record ParticipationRecord(Long id, Long campaignId, Long userId, int seq, LocalDate bizDate,
                                      String result, Long prizeId, BigDecimal cost, String grantStatus, String source,
                                      Instant participatedAt) {
    }

    /**
     * @param status effective status: AVAILABLE coupons past their end are reported as EXPIRED
     */
    public record CouponResponse(Long id, Long userId, Long campaignId, Long prizeId, Long participationId,
                                 String couponName, CouponType couponType, BigDecimal faceValue,
                                 BigDecimal discountPercent, BigDecimal minSpend, BigDecimal maxDiscount,
                                 Instant validFrom, Instant validTo, String status, Instant usedAt, Long orderId,
                                 Instant createdAt) {
    }

    public record StockIncreaseRequest(@NotNull @Min(1) @Max(1_000_000_000) Integer delta,
                                       @NotNull @Min(0) Integer version) {
    }

    public record ExtendRequest(@NotNull Instant endAt, @NotNull @Min(0) Integer version) {
    }

    /**
     * @param expireAt {@code null} = permanent
     */
    public record BlacklistRequest(@NotNull BlacklistType type, @NotBlank @Size(max = 64) String value,
                                   @NotBlank @Size(max = 500) String reason, Instant expireAt) {
    }

    public record BlacklistResponse(Long id, BlacklistType type, String value, String reason, Instant expireAt,
                                    String createdBy, Instant createdAt, Instant updatedAt) {
    }

    /**
     * @param value JSON value, e.g. {@code 60.00} or {@code 2}
     */
    public record SettingRequest(@NotNull JsonNode value) {
    }
}
