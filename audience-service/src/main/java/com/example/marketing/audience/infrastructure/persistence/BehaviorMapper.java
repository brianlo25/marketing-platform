package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.tag.BehaviorEventType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/BehaviorMapper.xml}.
 */
@Mapper
public interface BehaviorMapper {

    int increment(@Param("id") long id, @Param("userId") long userId, @Param("eventType") BehaviorEventType eventType,
                  @Param("bizDate") LocalDate bizDate, @Param("amount") BigDecimal amount, @Param("now") Instant now);

    List<BehaviorDailyPO> load(@Param("userIds") Collection<Long> userIds,
                               @Param("eventTypes") Collection<BehaviorEventType> eventTypes,
                               @Param("from") LocalDate from);
}
