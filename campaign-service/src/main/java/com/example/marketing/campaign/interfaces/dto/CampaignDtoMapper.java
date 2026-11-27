package com.example.marketing.campaign.interfaces.dto;

import com.example.marketing.api.campaign.CampaignBrief;
import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignDraft;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.model.PrizeDraft;
import com.example.marketing.campaign.domain.port.CampaignRepository.StatusLogEntry;
import java.util.List;
import java.util.Map;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * DTO ↔ domain conversion for the web layer.
 */
@Mapper
public interface CampaignDtoMapper {

    @Mapping(target = "minMemberLevel", source = "eligibility.minMemberLevel")
    @Mapping(target = "newCustomerOnly", source = "eligibility.newCustomerOnly")
    @Mapping(target = "audienceId", source = "eligibility.audienceId")
    @Mapping(target = "limitTotal", source = "limits.total")
    @Mapping(target = "limitDaily", source = "limits.daily")
    CampaignDraft toDraft(CampaignRequest request);

    @Mapping(target = "couponType", source = "coupon.type")
    @Mapping(target = "faceValue", source = "coupon.faceValue")
    @Mapping(target = "discountPercent", source = "coupon.discountPercent")
    @Mapping(target = "minSpend", source = "coupon.minSpend")
    @Mapping(target = "maxDiscount", source = "coupon.maxDiscount")
    @Mapping(target = "validType", source = "coupon.validity.type")
    @Mapping(target = "validFrom", source = "coupon.validity.from")
    @Mapping(target = "validTo", source = "coupon.validity.to")
    @Mapping(target = "validDays", source = "coupon.validity.days")
    PrizeDraft toDraft(CampaignRequest.Prize prize);

    @Mapping(target = "eligibility", source = "campaign")
    @Mapping(target = "limits", source = "campaign")
    CampaignResponse toResponse(Campaign campaign, @Context Map<Long, Long> remainingStock);

    CampaignResponse.Eligibility toEligibility(Campaign campaign);

    @Mapping(target = "total", source = "limitTotal")
    @Mapping(target = "daily", source = "limitDaily")
    CampaignResponse.Limits toLimits(Campaign campaign);

    @Mapping(target = "remainingRealtime", expression = "java(remainingStock.get(prize.getId()))")
    @Mapping(target = "coupon", source = "prize")
    CampaignResponse.Prize toResponse(Prize prize, @Context Map<Long, Long> remainingStock);

    @Mapping(target = "type", source = "couponType")
    @Mapping(target = "validity", source = "prize")
    CampaignResponse.Coupon toCoupon(Prize prize);

    @Mapping(target = "type", source = "validType")
    @Mapping(target = "from", source = "validFrom")
    @Mapping(target = "to", source = "validTo")
    @Mapping(target = "days", source = "validDays")
    CampaignResponse.Validity toValidity(Prize prize);

    default CampaignSummaryResponse toSummary(Campaign c) {
        return new CampaignSummaryResponse(c.getId(), c.getName(), c.getPlayType(), c.getStatus(), c.getStartAt(),
                c.getEndAt(), c.getPreheatStatus(), c.getPrizes().size(), c.getCreatedBy(), c.getCreatedAt(),
                c.getUpdatedAt(), c.getVersion());
    }

    CampaignStatusResponse toStatusResponse(Campaign campaign);

    default StatusLogResponse toResponse(StatusLogEntry entry) {
        var change = entry.change();
        return new StatusLogResponse(entry.id(), change.from(), change.to(), change.action(), change.operatorType(),
                change.operatorId(), change.reason(), change.at());
    }

    List<StatusLogResponse> toStatusLogResponses(List<StatusLogEntry> entries);

    default CampaignBrief toBrief(Campaign c) {
        return new CampaignBrief(c.getId(), c.getName(), c.getStatus().name(), c.getStartAt(), c.getEndAt());
    }
}
