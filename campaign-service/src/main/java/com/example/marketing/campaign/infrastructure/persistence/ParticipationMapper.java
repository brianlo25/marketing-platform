package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.port.ParticipationRepository.ParticipationSearch;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/ParticipationMapper.xml}.
 */
@Mapper
public interface ParticipationMapper {

    int insert(ParticipationPO participation);

    ParticipationPO findById(@Param("id") long id);

    int markGranted(@Param("id") long id, @Param("now") Instant now);

    List<ParticipationPO> search(@Param("q") ParticipationSearch search, @Param("offset") int offset,
                                 @Param("limit") int limit);

    int count(@Param("q") ParticipationSearch search);

    List<ParticipationPO> findByUser(@Param("userId") long userId, @Param("campaignId") Long campaignId,
                                     @Param("beforeId") Long beforeId, @Param("limit") int limit);

    List<IdCountPO> countIssuedByPrize(@Param("campaignId") long campaignId);

    Long sumCostCents(@Param("campaignId") long campaignId);

    java.util.Map<String, Object> countSummary(@Param("campaignId") long campaignId);

    List<IdCountPO> countByUserActiveBetween(@Param("campaignId") long campaignId, @Param("from") Instant from,
                                             @Param("to") Instant to);

    List<IdCountPO> countByUser(@Param("campaignId") long campaignId);
}
