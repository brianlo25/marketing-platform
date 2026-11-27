package com.example.marketing.campaign.application.participation;

import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.participation.BlacklistEntry;
import com.example.marketing.campaign.domain.participation.BlacklistEntry.BlacklistType;
import com.example.marketing.campaign.domain.port.BlacklistRepository;
import com.example.marketing.campaign.domain.port.CampaignJobLockKeys;
import com.example.marketing.campaign.domain.port.ParticipationCache;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.lock.JobLock;
import com.example.marketing.common.security.AdminPrincipal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Blacklist management (PRD CMP-403). The DB is the source; Redis sets are rebuilt every minute (changes take
 * effect within a minute) and right after each change.
 */
@Service
public class BlacklistService {

    public static final String LOCK_NAME = "blacklist-sync-job";
    private static final Logger log = LoggerFactory.getLogger(BlacklistService.class);

    private final BlacklistRepository repository;
    private final ParticipationCache cache;
    private final AuditLogWriter auditLog;
    private final IdGenerator idGenerator;
    private final JobLock jobLock;
    private final CampaignJobLockKeys lockKeys;
    private final TransactionTemplate tx;
    private final Clock clock;

    public BlacklistService(BlacklistRepository repository, ParticipationCache cache, AuditLogWriter auditLog,
                            IdGenerator idGenerator, JobLock jobLock, CampaignJobLockKeys lockKeys,
                            TransactionTemplate tx, Clock clock) {
        this.repository = repository;
        this.cache = cache;
        this.auditLog = auditLog;
        this.idGenerator = idGenerator;
        this.jobLock = jobLock;
        this.lockKeys = lockKeys;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * Adds an entry, or updates reason and expiry of an existing one.
     */
    public BlacklistEntry add(AdminPrincipal admin, BlacklistType type, String value, String reason,
                              Instant expireAt) {
        Instant now = now();
        BlacklistEntry saved = tx.execute(status -> {
            BlacklistEntry entry = repository.upsert(new BlacklistEntry(idGenerator.nextId(), type, value.trim(),
                    reason, expireAt == null ? null : expireAt.truncatedTo(ChronoUnit.MILLIS), admin.adminId(), now,
                    now));
            auditLog.write(admin, "BLACKLIST_ADD", "BLACKLIST", Long.toString(entry.id()),
                    detail(type, entry.value(), reason, expireAt));
            return entry;
        });
        syncQuietly(type);
        return saved;
    }

    public void remove(AdminPrincipal admin, long id) {
        BlacklistEntry entry = repository.findById(id)
                .orElseThrow(() -> new BizException(CampaignErrorCode.BLACKLIST_NOT_FOUND));
        tx.executeWithoutResult(status -> {
            repository.delete(id);
            auditLog.write(admin, "BLACKLIST_REMOVE", "BLACKLIST", Long.toString(id),
                    detail(entry.type(), entry.value(), entry.reason(), entry.expireAt()));
        });
        syncQuietly(entry.type());
    }

    public PageResult<BlacklistEntry> search(BlacklistType type, String value, PageQuery page) {
        String filter = value == null || value.isBlank() ? null : value.trim();
        int total = repository.count(type, filter);
        return new PageResult<>(total == 0 ? java.util.List.of()
                : repository.search(type, filter, page.offset(), page.size()), total, page.page(), page.size());
    }

    /**
     * Scheduled full rebuild of the Redis sets.
     */
    public boolean syncAll() {
        return jobLock.runExclusive(lockKeys.lockKey(LOCK_NAME), () -> {
            for (BlacklistType type : BlacklistType.values()) {
                sync(type);
            }
        });
    }

    void sync(BlacklistType type) {
        cache.replaceBlacklist(type, repository.findActive(type, now()));
    }

    private void syncQuietly(BlacklistType type) {
        try {
            sync(type);
        } catch (RuntimeException e) {
            log.warn("Blacklist {} sync failed; the scheduled sync will retry", type, e);
        }
    }

    private static Map<String, Object> detail(BlacklistType type, String value, String reason, Instant expireAt) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("type", type);
        detail.put("value", value);
        detail.put("reason", reason);
        detail.put("expireAt", expireAt);
        return detail;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
