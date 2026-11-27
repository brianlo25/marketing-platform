package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.task.ConversionGoal;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/ConversionMapper.xml}.
 */
@Mapper
public interface ConversionMapper {

    int insert(@Param("id") long id, @Param("messageId") long messageId, @Param("taskId") long taskId,
               @Param("userId") long userId, @Param("type") ConversionGoal type, @Param("refId") long refId,
               @Param("amount") BigDecimal amount, @Param("convertedAt") Instant convertedAt,
               @Param("now") Instant now);

    Map<String, Object> findAttributable(@Param("userId") long userId, @Param("goal") ConversionGoal goal,
                                         @Param("campaignId") Long campaignId, @Param("since") Instant since,
                                         @Param("until") Instant until);

    Map<String, Object> totals(@Param("taskId") long taskId);

    List<Map<String, Object>> amounts(@Param("ids") Collection<Long> messageIds);
}
