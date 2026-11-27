package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.participation.Participation;
import com.example.marketing.campaign.domain.port.ParticipationRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link ParticipationRepository}.
 */
@Repository
public class MyBatisParticipationRepository implements ParticipationRepository {

    private final ParticipationMapper mapper;
    private final ParticipationPersistenceConverter converter;

    public MyBatisParticipationRepository(ParticipationMapper mapper, ParticipationPersistenceConverter converter) {
        this.mapper = mapper;
        this.converter = converter;
    }

    /**
     * MySQL rolls back only the failed statement on a duplicate key, so the caller's transaction stays usable.
     */
    @Override
    public InsertResult insert(Participation participation) {
        ParticipationPO po = converter.toPO(participation);
        po.setCreatedAt(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
        po.setUpdatedAt(po.getCreatedAt());
        try {
            mapper.insert(po);
            return InsertResult.INSERTED;
        } catch (DuplicateKeyException e) {
            return mapper.findById(participation.id()) != null ? InsertResult.ALREADY_EXISTS : InsertResult.CONFLICT;
        }
    }

    @Override
    public Optional<Participation> findById(long id) {
        return Optional.ofNullable(mapper.findById(id)).map(converter::toDomain);
    }

    @Override
    public boolean markGranted(long id, Instant now) {
        return mapper.markGranted(id, now) == 1;
    }

    @Override
    public List<Participation> search(ParticipationSearch search, int offset, int limit) {
        return mapper.search(search, offset, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public int count(ParticipationSearch search) {
        return mapper.count(search);
    }

    @Override
    public List<Participation> findByUser(long userId, Long campaignId, Long beforeId, int limit) {
        return mapper.findByUser(userId, campaignId, beforeId, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public Map<Long, Long> countIssuedByPrize(long campaignId) {
        Map<Long, Long> counts = new LinkedHashMap<>();
        mapper.countIssuedByPrize(campaignId).forEach(row -> counts.put(row.getId(), row.getCnt()));
        return counts;
    }

    @Override
    public long[] countSummary(long campaignId) {
        java.util.Map<String, Object> row = mapper.countSummary(campaignId);
        return new long[]{number(row, "participants"), number(row, "participations"), number(row, "wins")};
    }

    private static long number(java.util.Map<String, Object> row, String key) {
        Object value = row == null ? null : (row.containsKey(key) ? row.get(key) : row.get(key.toUpperCase()));
        return value == null ? 0 : ((Number) value).longValue();
    }

    @Override
    public long sumCostCents(long campaignId) {
        Long sum = mapper.sumCostCents(campaignId);
        return sum == null ? 0 : sum;
    }

    @Override
    public Map<Long, Integer> countByUserActiveBetween(long campaignId, Instant from, Instant to) {
        return toMap(mapper.countByUserActiveBetween(campaignId, from, to));
    }

    @Override
    public Map<Long, Integer> countByUser(long campaignId) {
        return toMap(mapper.countByUser(campaignId));
    }

    private static Map<Long, Integer> toMap(List<IdCountPO> rows) {
        Map<Long, Integer> counts = new LinkedHashMap<>();
        rows.forEach(row -> counts.put(row.getId(), (int) row.getCnt()));
        return counts;
    }
}
