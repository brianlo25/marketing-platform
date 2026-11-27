package com.example.marketing.campaign.interfaces.dto;

import com.example.marketing.campaign.application.participation.ParticipationQueryService.AppCampaignView;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.participation.BlacklistEntry;
import com.example.marketing.campaign.domain.participation.Participation;
import com.example.marketing.campaign.domain.participation.UserCoupon;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.AppCampaignResponse;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.AppPrize;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.BlacklistResponse;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.CouponResponse;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.ParticipationRecord;
import java.time.Instant;
import java.util.Map;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * Domain → DTO conversion for the participation-related APIs.
 */
@Mapper
public interface ParticipationDtoMapper {

    ParticipationRecord toRecord(Participation participation);

    @Mapping(target = "status", expression = "java(coupon.effectiveStatus(now))")
    CouponResponse toResponse(UserCoupon coupon, @Context Instant now);

    BlacklistResponse toResponse(BlacklistEntry entry);

    default AppCampaignResponse toResponse(AppCampaignView view) {
        var c = view.campaign();
        return new AppCampaignResponse(c.getId(), c.getName(), c.getDescription(), c.getPlayType(), c.getStatus(),
                c.getStartAt(), c.getEndAt(), c.getPrizes().stream().map(p -> toPrize(p, view.prizeAvailable()))
                .toList(), view.remainingTotal(), view.remainingToday());
    }

    default AppPrize toPrize(Prize prize, Map<Long, Boolean> available) {
        return new AppPrize(prize.getId(), prize.getName(), prize.getCouponType(), prize.getProbabilityBp(),
                available.getOrDefault(prize.getId(), false));
    }
}
