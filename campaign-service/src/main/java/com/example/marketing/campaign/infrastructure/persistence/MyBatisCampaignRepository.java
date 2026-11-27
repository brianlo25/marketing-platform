package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignAction;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.model.StatusChange;
import com.example.marketing.campaign.domain.port.CampaignRepository;
import com.example.marketing.campaign.domain.port.CampaignSearch;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link CampaignRepository}. Multi-statement operations rely on the caller's
 * transaction (application layer).
 */
@Repository
public class MyBatisCampaignRepository implements CampaignRepository {

    private final CampaignMapper campaignMapper;
    private final CampaignPrizeMapper prizeMapper;
    private final CampaignStatusLogMapper statusLogMapper;
    private final CampaignPersistenceConverter converter;

    public MyBatisCampaignRepository(CampaignMapper campaignMapper, CampaignPrizeMapper prizeMapper,
                                     CampaignStatusLogMapper statusLogMapper, CampaignPersistenceConverter converter) {
        this.campaignMapper = campaignMapper;
        this.prizeMapper = prizeMapper;
        this.statusLogMapper = statusLogMapper;
        this.converter = converter;
    }

    @Override
    public Optional<Campaign> findById(long id) {
        CampaignPO po = campaignMapper.findById(id);
        if (po == null) {
            return Optional.empty();
        }
        return Optional.of(converter.toDomain(po, prizeMapper.findByCampaignId(id)));
    }

    @Override
    public void insert(Campaign campaign) {
        campaignMapper.insert(converter.toPO(campaign));
        insertPrizes(campaign);
    }

    @Override
    public boolean updateDraft(Campaign campaign, int expectedVersion) {
        if (campaignMapper.updateDraft(converter.toPO(campaign), expectedVersion) != 1) {
            return false;
        }
        prizeMapper.deleteByCampaignId(campaign.getId());
        insertPrizes(campaign);
        return true;
    }

    @Override
    public boolean updateLifecycle(Campaign campaign, CampaignStatus expectedStatus, int expectedVersion) {
        if (campaignMapper.updateLifecycle(converter.toPO(campaign), expectedStatus, expectedVersion) != 1) {
            return false;
        }
        for (Prize prize : campaign.getPrizes()) {
            CampaignPrizePO po = converter.toPO(prize);
            po.setUpdatedAt(campaign.getUpdatedAt());
            prizeMapper.updateUnitCost(po);
        }
        return true;
    }

    @Override
    public boolean markDeleted(Campaign campaign, int expectedVersion) {
        return campaignMapper.markDeleted(campaign.getId(), expectedVersion, campaign.getUpdatedAt()) == 1;
    }

    @Override
    public boolean updatePreheatStatus(long id, PreheatStatus status, Instant preheatedAt, Instant now) {
        return campaignMapper.updatePreheatStatus(id, status, preheatedAt, now) == 1;
    }

    @Override
    public CampaignPage search(CampaignSearch search, int offset, int limit) {
        String pattern = likePattern(search.keyword());
        int total = campaignMapper.count(search, pattern);
        if (total == 0) {
            return new CampaignPage(List.of(), 0);
        }
        List<CampaignPO> rows = campaignMapper.search(search, pattern, offset, limit);
        Map<Long, List<CampaignPrizePO>> prizes = rows.isEmpty() ? Map.of()
                : prizeMapper.findByCampaignIds(rows.stream().map(CampaignPO::getId).toList()).stream()
                .collect(Collectors.groupingBy(CampaignPrizePO::getCampaignId));
        List<Campaign> items = rows.stream()
                .map(row -> converter.toDomain(row, prizes.getOrDefault(row.getId(), List.of())))
                .toList();
        return new CampaignPage(items, total);
    }

    @Override
    public void updateIssuedCounts(long campaignId, Map<Long, Long> issuedByPrize, Instant now) {
        issuedByPrize.forEach((prizeId, count) -> prizeMapper.updateIssuedCount(campaignId, prizeId, count, now));
    }

    @Override
    public boolean increaseStock(long campaignId, long prizeId, int delta, int expectedVersion, Instant now) {
        if (campaignMapper.touchRunning(campaignId, expectedVersion, null, now) != 1) {
            return false;
        }
        return prizeMapper.increaseStock(campaignId, prizeId, delta, now) == 1;
    }

    @Override
    public boolean extendEnd(long campaignId, Instant endAt, int expectedVersion, Instant now) {
        return campaignMapper.touchRunning(campaignId, expectedVersion, endAt, now) == 1;
    }

    @Override
    public List<Long> findIdsByStatusStartingBefore(CampaignStatus status, Instant startBefore, int limit) {
        return campaignMapper.findIdsByStatusStartingBefore(status, startBefore, limit);
    }

    @Override
    public List<Long> findIdsByStatusEndingBefore(CampaignStatus status, Instant endBefore, int limit) {
        return campaignMapper.findIdsByStatusEndingBefore(status, endBefore, limit);
    }

    @Override
    public List<IdStatus> findStatusesForSync(Instant finishedSince, int limit) {
        return campaignMapper.findStatusesForSync(finishedSince, limit).stream()
                .map(row -> new IdStatus(row.getId(), row.getStatus()))
                .toList();
    }

    @Override
    public void appendStatusLog(long logId, StatusChange change) {
        statusLogMapper.insert(converter.toPO(logId, change));
    }

    @Override
    public List<StatusLogEntry> findStatusLogs(long campaignId) {
        return statusLogMapper.findByCampaignId(campaignId).stream()
                .map(log -> new StatusLogEntry(log.getId(), converter.toDomain(log)))
                .toList();
    }

    @Override
    public Optional<CampaignAction> findLastAction(long campaignId) {
        return Optional.ofNullable(statusLogMapper.findLastAction(campaignId));
    }

    private void insertPrizes(Campaign campaign) {
        if (campaign.getPrizes().isEmpty()) {
            return;
        }
        List<CampaignPrizePO> rows = campaign.getPrizes().stream().map(prize -> {
            CampaignPrizePO po = converter.toPO(prize);
            po.setCreatedAt(campaign.getUpdatedAt());
            po.setUpdatedAt(campaign.getUpdatedAt());
            return po;
        }).toList();
        prizeMapper.insertBatch(rows);
    }

    /**
     * Escapes LIKE wildcards ({@code !} is the escape character in the mapper) and wraps for a contains match.
     */
    static String likePattern(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String escaped = keyword.trim().replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }
}
