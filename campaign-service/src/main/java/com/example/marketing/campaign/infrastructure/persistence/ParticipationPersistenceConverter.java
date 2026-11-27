package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.participation.BlacklistEntry;
import com.example.marketing.campaign.domain.participation.Participation;
import com.example.marketing.campaign.domain.participation.UserCoupon;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * PO ↔ domain conversion for participations, coupons and the blacklist.
 */
@Mapper
public interface ParticipationPersistenceConverter {

    Participation toDomain(ParticipationPO po);

    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "version", ignore = true)
    ParticipationPO toPO(Participation participation);

    UserCoupon toDomain(UserCouponPO po);

    @Mapping(target = "updatedAt", source = "createdAt")
    @Mapping(target = "expiringNotified", constant = "false")
    @Mapping(target = "version", ignore = true)
    UserCouponPO toPO(UserCoupon coupon);

    BlacklistEntry toDomain(BlacklistPO po);

    @Mapping(target = "version", ignore = true)
    BlacklistPO toPO(BlacklistEntry entry);
}
