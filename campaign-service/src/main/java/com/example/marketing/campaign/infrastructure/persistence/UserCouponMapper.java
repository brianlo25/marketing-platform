package com.example.marketing.campaign.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/UserCouponMapper.xml}.
 */
@Mapper
public interface UserCouponMapper {

    int insert(UserCouponPO coupon);

    List<UserCouponPO> findByUser(@Param("userId") long userId, @Param("status") String status,
                                  @Param("now") Instant now, @Param("beforeId") Long beforeId,
                                  @Param("limit") int limit);

    List<UserCouponPO> search(@Param("userId") Long userId, @Param("campaignId") Long campaignId,
                              @Param("status") String status, @Param("offset") int offset, @Param("limit") int limit);

    int count(@Param("userId") Long userId, @Param("campaignId") Long campaignId, @Param("status") String status);

    int expire(@Param("now") Instant now, @Param("limit") int limit);

    List<UserCouponPO> findExpiring(@Param("now") Instant now, @Param("until") Instant until,
                                    @Param("limit") int limit);

    int markExpiringNotified(@Param("id") long id, @Param("now") Instant now);

    List<UserCouponPO> findByIds(@Param("ids") java.util.Collection<Long> ids);

    int markUsed(@Param("ids") java.util.Collection<Long> ids, @Param("orderId") long orderId,
                 @Param("at") Instant at);

    List<java.util.Map<String, Object>> countByPrizeAndStatus(@Param("campaignId") long campaignId);
}
