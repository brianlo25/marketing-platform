package com.example.marketing.campaign.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/ReconcileReportMapper.xml}.
 */
@Mapper
public interface ReconcileReportMapper {

    int insert(ReconcileReportPO report);

    Instant lastWindowEnd(@Param("campaignId") long campaignId);

    List<ReconcileReportPO> search(@Param("campaignId") Long campaignId, @Param("status") String status,
                                   @Param("offset") int offset, @Param("limit") int limit);

    int count(@Param("campaignId") Long campaignId, @Param("status") String status);
}
