package com.example.marketing.campaign.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/RedemptionMapper.xml}.
 */
@Mapper
public interface RedemptionMapper {

    int insert(@Param("id") long id, @Param("orderId") long orderId, @Param("userId") long userId,
               @Param("orderAmount") BigDecimal orderAmount, @Param("couponIds") String couponIds,
               @Param("result") String result, @Param("failReason") String failReason, @Param("at") Instant at);

    String resultOf(@Param("orderId") long orderId);
}
