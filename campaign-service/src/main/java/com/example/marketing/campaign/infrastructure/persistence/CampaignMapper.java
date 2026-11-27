package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import com.example.marketing.campaign.domain.port.CampaignSearch;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/CampaignMapper.xml}.
 */
@Mapper
public interface CampaignMapper {

    int insert(CampaignPO campaign);

    CampaignPO findById(@Param("id") long id);

    int updateDraft(@Param("c") CampaignPO campaign, @Param("expectedVersion") int expectedVersion);

    int updateLifecycle(@Param("c") CampaignPO campaign, @Param("expectedStatus") CampaignStatus expectedStatus,
                        @Param("expectedVersion") int expectedVersion);

    /**
     * Version bump of a RUNNING campaign, optionally moving its end time.
     */
    int touchRunning(@Param("id") long id, @Param("expectedVersion") int expectedVersion,
                     @Param("endAt") Instant endAt, @Param("updatedAt") Instant updatedAt);

    int markDeleted(@Param("id") long id, @Param("expectedVersion") int expectedVersion,
                    @Param("updatedAt") Instant updatedAt);

    int updatePreheatStatus(@Param("id") long id, @Param("status") PreheatStatus status,
                            @Param("preheatedAt") Instant preheatedAt, @Param("updatedAt") Instant updatedAt);

    /**
     * @param keywordPattern LIKE pattern with wildcards already escaped, or {@code null}
     */
    List<CampaignPO> search(@Param("q") CampaignSearch search, @Param("keywordPattern") String keywordPattern,
                            @Param("offset") int offset, @Param("limit") int limit);

    int count(@Param("q") CampaignSearch search, @Param("keywordPattern") String keywordPattern);

    List<Long> findIdsByStatusStartingBefore(@Param("status") CampaignStatus status,
                                             @Param("startBefore") Instant startBefore, @Param("limit") int limit);

    List<Long> findIdsByStatusEndingBefore(@Param("status") CampaignStatus status,
                                           @Param("endBefore") Instant endBefore, @Param("limit") int limit);

    /**
     * @return rows with only {@code id} and {@code status} populated
     */
    List<CampaignPO> findStatusesForSync(@Param("finishedSince") Instant finishedSince, @Param("limit") int limit);
}
