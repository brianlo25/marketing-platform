package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.participation.BlacklistEntry;
import com.example.marketing.campaign.domain.participation.BlacklistEntry.BlacklistType;
import com.example.marketing.campaign.domain.participation.ReconcileReport;
import com.example.marketing.campaign.domain.participation.ReconcileReport.PrizeDiff;
import com.example.marketing.campaign.domain.participation.UserCoupon;
import com.example.marketing.campaign.domain.port.BlacklistRepository;
import com.example.marketing.campaign.domain.port.ReconcileReportRepository;
import com.example.marketing.campaign.domain.port.UserCouponRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementations of the coupon, blacklist and reconciliation report repositories.
 */
@Repository
public class MyBatisCouponAndBlacklistRepository
        implements UserCouponRepository, BlacklistRepository, ReconcileReportRepository {

    private final UserCouponMapper couponMapper;
    private final BlacklistMapper blacklistMapper;
    private final ReconcileReportMapper reportMapper;
    private final ParticipationPersistenceConverter converter;
    private final ObjectMapper objectMapper;

    public MyBatisCouponAndBlacklistRepository(UserCouponMapper couponMapper, BlacklistMapper blacklistMapper,
                                               ReconcileReportMapper reportMapper,
                                               ParticipationPersistenceConverter converter,
                                               ObjectMapper objectMapper) {
        this.couponMapper = couponMapper;
        this.blacklistMapper = blacklistMapper;
        this.reportMapper = reportMapper;
        this.converter = converter;
        this.objectMapper = objectMapper;
    }

    // ---- coupons

    @Override
    public boolean insert(UserCoupon coupon) {
        try {
            couponMapper.insert(converter.toPO(coupon));
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public List<UserCoupon> findByUser(long userId, String status, Instant now, Long beforeId, int limit) {
        return couponMapper.findByUser(userId, status, now, beforeId, limit).stream().map(converter::toDomain)
                .toList();
    }

    @Override
    public List<UserCoupon> search(Long userId, Long campaignId, String status, int offset, int limit) {
        return couponMapper.search(userId, campaignId, status, offset, limit).stream().map(converter::toDomain)
                .toList();
    }

    @Override
    public int count(Long userId, Long campaignId, String status) {
        return couponMapper.count(userId, campaignId, status);
    }

    @Override
    public int expire(Instant now, int limit) {
        return couponMapper.expire(now, limit);
    }

    @Override
    public List<UserCoupon> findExpiring(Instant now, Instant until, int limit) {
        return couponMapper.findExpiring(now, until, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public boolean markExpiringNotified(long id, Instant now) {
        return couponMapper.markExpiringNotified(id, now) == 1;
    }

    @Override
    public List<UserCoupon> findByIds(java.util.Collection<Long> ids) {
        return ids.isEmpty() ? List.of() : couponMapper.findByIds(ids).stream().map(converter::toDomain).toList();
    }

    @Override
    public int markUsed(java.util.Collection<Long> ids, long orderId, Instant at) {
        return ids.isEmpty() ? 0 : couponMapper.markUsed(ids, orderId, at);
    }

    @Override
    public java.util.Map<Long, java.util.Map<String, Long>> countByPrizeAndStatus(long campaignId) {
        java.util.Map<Long, java.util.Map<String, Long>> counts = new java.util.HashMap<>();
        for (java.util.Map<String, Object> row : couponMapper.countByPrizeAndStatus(campaignId)) {
            long prizeId = ((Number) value(row, "prizeId")).longValue();
            counts.computeIfAbsent(prizeId, p -> new java.util.HashMap<>())
                    .put(value(row, "status").toString(), ((Number) value(row, "total")).longValue());
        }
        return counts;
    }

    private static Object value(java.util.Map<String, Object> row, String key) {
        Object value = row.get(key);
        return value != null ? value : row.get(key.toUpperCase());
    }

    // ---- blacklist

    @Override
    public BlacklistEntry upsert(BlacklistEntry entry) {
        blacklistMapper.upsert(converter.toPO(entry));
        return converter.toDomain(blacklistMapper.findByTypeValue(entry.type(), entry.value()));
    }

    @Override
    public Optional<BlacklistEntry> findById(long id) {
        return Optional.ofNullable(blacklistMapper.findById(id)).map(converter::toDomain);
    }

    @Override
    public boolean delete(long id) {
        return blacklistMapper.delete(id) == 1;
    }

    @Override
    public List<BlacklistEntry> search(BlacklistType type, String value, int offset, int limit) {
        return blacklistMapper.search(type, value, offset, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public int count(BlacklistType type, String value) {
        return blacklistMapper.count(type, value);
    }

    @Override
    public List<BlacklistEntry> findActive(BlacklistType type, Instant now) {
        return blacklistMapper.findActive(type, now).stream().map(converter::toDomain).toList();
    }

    // ---- reconciliation reports

    @Override
    public void insert(ReconcileReport report) {
        ReconcileReportPO po = new ReconcileReportPO();
        po.setId(report.id());
        po.setCampaignId(report.campaignId());
        po.setTriggerType(report.triggerType());
        po.setWindowEnd(report.windowEnd());
        po.setJournalChecked(report.journalChecked());
        po.setJournalRepaired(report.journalRepaired());
        po.setJournalReverted(report.journalReverted());
        po.setPrizeDiffs(toJson(report.prizeDiffs()));
        po.setBudgetDiff(report.budgetDiff());
        po.setUserCountFixed(report.userCountFixed());
        po.setStatus(report.status());
        po.setCreatedAt(report.createdAt());
        reportMapper.insert(po);
    }

    @Override
    public Optional<Instant> lastWindowEnd(long campaignId) {
        return Optional.ofNullable(reportMapper.lastWindowEnd(campaignId));
    }

    @Override
    public List<ReconcileReport> search(Long campaignId, String status, int offset, int limit) {
        return reportMapper.search(campaignId, status, offset, limit).stream().map(this::toReport).toList();
    }

    @Override
    public int count(Long campaignId, String status) {
        return reportMapper.count(campaignId, status);
    }

    private ReconcileReport toReport(ReconcileReportPO po) {
        List<PrizeDiff> diffs;
        try {
            diffs = po.getPrizeDiffs() == null ? List.of()
                    : objectMapper.readValue(po.getPrizeDiffs(), new TypeReference<List<PrizeDiff>>() { });
        } catch (JsonProcessingException e) {
            diffs = List.of();
        }
        return new ReconcileReport(po.getId(), po.getCampaignId(), po.getTriggerType(), po.getWindowEnd(),
                po.getJournalChecked(), po.getJournalRepaired(), po.getJournalReverted(), diffs, po.getBudgetDiff(),
                po.getUserCountFixed(), po.getStatus(), po.getCreatedAt());
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
