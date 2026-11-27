package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.audience.domain.audience.Audience;
import com.example.marketing.audience.domain.audience.AudienceRepository;
import com.example.marketing.audience.domain.audience.AudienceRepository.AudienceQuery;
import com.example.marketing.audience.domain.audience.AudienceStatus;
import com.example.marketing.audience.domain.audience.AudienceType;
import com.example.marketing.audience.domain.audience.AudienceVersion;
import com.example.marketing.audience.domain.reference.AudienceReference;
import com.example.marketing.audience.domain.reference.ReferenceRepository;
import com.example.marketing.audience.domain.rule.CompiledRule;
import com.example.marketing.audience.domain.rule.RawRuleNode;
import com.example.marketing.audience.domain.snapshot.Snapshot;
import com.example.marketing.audience.domain.snapshot.SnapshotRepository;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.security.AdminPrincipal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Audience CRUD and versioning (PRD AUD-004~006, 6.9.4). Every rule change inserts an immutable version and
 * moves the current version pointer in the same transaction; versions are never updated or deleted.
 */
@Service
public class AudienceService {

    static final String RESOURCE_TYPE = "AUDIENCE";

    private final AudienceRepository audiences;
    private final SnapshotRepository snapshots;
    private final ReferenceRepository references;
    private final RuleTrees ruleTrees;
    private final IdGenerator idGenerator;
    private final AuditLogWriter auditLog;
    private final TransactionTemplate tx;
    private final Clock clock;

    public AudienceService(AudienceRepository audiences, SnapshotRepository snapshots, ReferenceRepository references,
                           RuleTrees ruleTrees, IdGenerator idGenerator, AuditLogWriter auditLog,
                           TransactionTemplate tx, Clock clock) {
        this.audiences = audiences;
        this.snapshots = snapshots;
        this.references = references;
        this.ruleTrees = ruleTrees;
        this.idGenerator = idGenerator;
        this.auditLog = auditLog;
        this.tx = tx;
        this.clock = clock;
    }

    public Audience create(AdminPrincipal admin, String name, String description, AudienceType type,
                           RawRuleNode ruleTree) {
        requireName(name);
        if (type == null) {
            throw invalid("type", "is required");
        }
        if (ruleTree == null) {
            throw invalid("ruleTree", "is required");
        }
        CompiledRule rule = ruleTrees.compileNew(ruleTree);
        Instant now = now();
        Audience audience = Audience.create(idGenerator.nextId(), name.trim(), description, type, admin.adminId(), now);
        tx.executeWithoutResult(status -> {
            audiences.insert(audience);
            audiences.insertVersion(version(audience.getId(), 1, ruleTree, rule, admin, now));
            auditLog.write(admin, "AUDIENCE_CREATE", RESOURCE_TYPE, audience.getId().toString(),
                    Map.of("type", type.name(), "versionNo", 1));
        });
        return get(audience.getId());
    }

    /**
     * Renames, and with {@code ruleTree} adds version N+1 (PRD 6.9.4 rule 1).
     */
    public Audience update(AdminPrincipal admin, long id, String name, String description, RawRuleNode ruleTree) {
        requireName(name);
        Audience current = get(id);
        CompiledRule rule = ruleTree == null ? null : ruleTrees.compileNew(ruleTree);
        if (rule != null) {
            current.requireRuleOrigin();
        }
        Instant now = now();
        Audience renamed = current.rename(name.trim(), description, now);
        Audience changed = rule == null ? renamed : renamed.nextVersion(now);
        tx.executeWithoutResult(status -> {
            if (!audiences.update(changed, current.getVersion())) {
                throw new BizException(CommonErrorCode.VERSION_CONFLICT);
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("name", changed.getName());
            if (rule != null) {
                audiences.insertVersion(version(id, changed.getCurrentVersion(), ruleTree, rule, admin, now));
                detail.put("versionNo", changed.getCurrentVersion());
            }
            auditLog.write(admin, "AUDIENCE_UPDATE", RESOURCE_TYPE, Long.toString(id), detail);
        });
        return get(id);
    }

    public Audience get(long id) {
        return audiences.findById(id).orElseThrow(() -> new BizException(AudienceErrorCode.AUDIENCE_NOT_FOUND));
    }

    public Detail detail(long id) {
        Audience audience = get(id);
        AudienceVersion version = audience.getCurrentVersion() == null ? null
                : audiences.findVersion(id, audience.getCurrentVersion()).orElse(null);
        Snapshot latest = audience.getLatestSnapshotId() == null ? null
                : snapshots.findById(audience.getLatestSnapshotId()).orElse(null);
        return new Detail(audience, version, latest, references.countActive(id));
    }

    public PageResult<Audience> list(AudienceType type, AudienceStatus status, String keyword, PageQuery page) {
        AudienceQuery query = new AudienceQuery(type, status, keyword);
        int total = audiences.count(query);
        if (total == 0) {
            return PageResult.empty(page.page(), page.size());
        }
        return new PageResult<>(audiences.search(query, page.offset(), page.size()), total, page.page(), page.size());
    }

    public Audience disable(AdminPrincipal admin, long id) {
        return changeStatus(admin, id, AudienceStatus.DISABLED);
    }

    public Audience enable(AdminPrincipal admin, long id) {
        return changeStatus(admin, id, AudienceStatus.ACTIVE);
    }

    /**
     * Soft delete; referenced audiences cannot be deleted (PRD 6.9.4 rule 4).
     */
    public void delete(AdminPrincipal admin, long id) {
        Audience audience = get(id);
        if (references.countActive(id) > 0) {
            throw new BizException(AudienceErrorCode.AUDIENCE_REFERENCED);
        }
        tx.executeWithoutResult(status -> {
            if (!audiences.update(audience.markDeleted(now()), audience.getVersion())) {
                throw new BizException(CommonErrorCode.VERSION_CONFLICT);
            }
            auditLog.write(admin, "AUDIENCE_DELETE", RESOURCE_TYPE, Long.toString(id), null);
        });
    }

    public List<AudienceVersion> versions(long id) {
        get(id);
        return audiences.listVersions(id);
    }

    public AudienceVersion version(long id, int versionNo) {
        get(id);
        return audiences.findVersion(id, versionNo)
                .orElseThrow(() -> new BizException(AudienceErrorCode.AUDIENCE_VERSION_NOT_FOUND));
    }

    public List<AudienceReference> references(long id) {
        get(id);
        return references.listByAudience(id);
    }

    public Optional<AudienceVersion> findVersion(long id, int versionNo) {
        return audiences.findVersion(id, versionNo);
    }

    private Audience changeStatus(AdminPrincipal admin, long id, AudienceStatus target) {
        Audience audience = get(id);
        if (audience.getStatus() == target) {
            return audience;
        }
        Audience changed = target == AudienceStatus.ACTIVE ? audience.enable(now()) : audience.disable(now());
        tx.executeWithoutResult(status -> {
            if (!audiences.update(changed, audience.getVersion())) {
                throw new BizException(CommonErrorCode.VERSION_CONFLICT);
            }
            auditLog.write(admin, target == AudienceStatus.ACTIVE ? "AUDIENCE_ENABLE" : "AUDIENCE_DISABLE",
                    RESOURCE_TYPE, Long.toString(id), null);
        });
        return get(id);
    }

    private AudienceVersion version(long audienceId, int versionNo, RawRuleNode tree, CompiledRule rule,
                                    AdminPrincipal admin, Instant now) {
        return new AudienceVersion(idGenerator.nextId(), audienceId, versionNo, tree, rule.leafCount(), rule.depth(),
                admin.adminId(), now);
    }

    static void requireName(String name) {
        if (name == null || name.isBlank() || name.trim().length() > 100) {
            throw invalid("name", "is required (at most 100 characters)");
        }
    }

    static BizException invalid(String field, String message) {
        return new BizException(CommonErrorCode.BAD_REQUEST, field + " " + message,
                List.of(new FieldViolation(field, message)));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    /**
     * Audience with its current rule, latest completed snapshot and number of active references.
     */
    public record Detail(Audience audience, AudienceVersion currentVersion, Snapshot latestSnapshot,
                         int activeReferences) {
    }
}
