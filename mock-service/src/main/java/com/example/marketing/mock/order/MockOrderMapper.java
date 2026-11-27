package com.example.marketing.mock.order;

import java.math.BigDecimal;
import java.time.Instant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * {@code mock_order} (docs/design/02-erd.md section 4); SQL in {@code mapper/MockOrderMapper.xml}.
 */
@Mapper
public interface MockOrderMapper {

    int insert(@Param("id") long id, @Param("userId") long userId, @Param("amount") BigDecimal amount,
               @Param("couponIds") String couponIds, @Param("paidAt") Instant paidAt);
}
