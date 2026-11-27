package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.audience.domain.audience.Audience;
import com.example.marketing.audience.domain.audience.AudienceRepository;
import com.example.marketing.audience.domain.audience.AudienceType;
import com.example.marketing.audience.domain.audience.AudienceVersion;
import com.example.marketing.audience.domain.port.AudienceCaches;
import com.example.marketing.audience.domain.rule.CompiledRule;
import com.example.marketing.audience.domain.rule.RuleEvaluator;
import com.example.marketing.audience.domain.rule.UserFacts;
import com.example.marketing.audience.domain.rule.UserFactsLoader;
import com.example.marketing.audience.domain.snapshot.Snapshot;
import com.example.marketing.audience.domain.snapshot.SnapshotRepository;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.time.BusinessClock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Audience membership (PRD AUD-008, 6.9.6): by a version (dynamic, evaluated on current data) or by a snapshot
 * (point lookups in {@code uk_snapshot_user}). Results are cached for 60 seconds per audience, version or
 * snapshot, and user.
 */
@Service
public class MatchService {

    public static final int MAX_USERS = 100;

    private final AudienceRepository audiences;
    private final SnapshotRepository snapshots;
    private final UserFactsLoader factsLoader;
    private final AudienceCaches caches;
    private final RuleTrees ruleTrees;
    private final Clock clock;
    private final Timer dynamicTimer;
    private final Timer snapshotTimer;

    public MatchService(AudienceRepository audiences, SnapshotRepository snapshots, UserFactsLoader factsLoader,
                        AudienceCaches caches, RuleTrees ruleTrees, Clock clock, MeterRegistry meterRegistry) {
        this.audiences = audiences;
        this.snapshots = snapshots;
        this.factsLoader = factsLoader;
        this.caches = caches;
        this.ruleTrees = ruleTrees;
        this.clock = clock;
        this.dynamicTimer = Timer.builder("mkt_audience_match_seconds").tag("mode", "DYNAMIC")
                .publishPercentileHistogram().register(meterRegistry);
        this.snapshotTimer = Timer.builder("mkt_audience_match_seconds").tag("mode", "SNAPSHOT")
                .publishPercentileHistogram().register(meterRegistry);
    }

    /**
     * Members among {@code userIds}. With neither {@code versionNo} nor {@code snapshotId}, STATIC audiences use
     * the latest completed snapshot and DYNAMIC ones the current version.
     */
    public Set<Long> match(long audienceId, Integer versionNo, Long snapshotId, List<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "userIds must not be empty");
        }
        if (userIds.size() > MAX_USERS) {
            throw new BizException(AudienceErrorCode.BATCH_SIZE_EXCEEDED, "At most " + MAX_USERS + " users");
        }
        if (versionNo != null && snapshotId != null) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "Give versionNo or snapshotId, not both");
        }
        Audience audience = audiences.findById(audienceId)
                .orElseThrow(() -> new BizException(AudienceErrorCode.AUDIENCE_NOT_FOUND));
        Set<Long> users = new LinkedHashSet<>(userIds);
        if (snapshotId != null) {
            return bySnapshot(audience, snapshotId, users);
        }
        if (versionNo != null) {
            return byVersion(audience, versionNo, users);
        }
        if (audience.getType() == AudienceType.STATIC) {
            if (audience.getLatestSnapshotId() == null) {
                throw new BizException(AudienceErrorCode.SNAPSHOT_NOT_READY);
            }
            return bySnapshot(audience, audience.getLatestSnapshotId(), users);
        }
        return byVersion(audience, audience.getCurrentVersion(), users);
    }

    public boolean matches(long audienceId, Integer versionNo, Long snapshotId, long userId) {
        return match(audienceId, versionNo, snapshotId, List.of(userId)).contains(userId);
    }

    private Set<Long> bySnapshot(Audience audience, long snapshotId, Set<Long> users) {
        return snapshotTimer.record(() -> {
            Snapshot snapshot = snapshots.findById(snapshotId)
                    .filter(s -> s.audienceId() == audience.getId())
                    .orElseThrow(() -> new BizException(AudienceErrorCode.SNAPSHOT_NOT_FOUND));
            if (!snapshot.isCompleted()) {
                throw new BizException(AudienceErrorCode.SNAPSHOT_NOT_READY);
            }
            String ref = "s" + snapshotId;
            return cached(audience.getId(), ref, users, missing -> {
                Set<Long> members = snapshots.findMembers(snapshotId, missing);
                Map<Long, Boolean> results = new HashMap<>();
                missing.forEach(u -> results.put(u, members.contains(u)));
                return results;
            });
        });
    }

    private Set<Long> byVersion(Audience audience, int versionNo, Set<Long> users) {
        audience.requireRuleOrigin();
        return dynamicTimer.record(() -> {
            AudienceVersion version = caches.version(audience.getId(), versionNo,
                            () -> audiences.findVersion(audience.getId(), versionNo))
                    .orElseThrow(() -> new BizException(AudienceErrorCode.AUDIENCE_VERSION_NOT_FOUND));
            CompiledRule rule = ruleTrees.compileStored(version);
            String ref = "v" + versionNo;
            return cached(audience.getId(), ref, users, missing -> {
                Instant now = clock.instant();
                Map<Long, UserFacts> facts = factsLoader.load(missing, rule.needs(), BusinessClock.bizDate(now));
                Map<Long, Boolean> results = new HashMap<>();
                facts.forEach((userId, f) -> results.put(userId, RuleEvaluator.matches(rule.root(), f, now)));
                return results;
            });
        });
    }

    private Set<Long> cached(long audienceId, String ref, Set<Long> users,
                             java.util.function.Function<Set<Long>, Map<Long, Boolean>> compute) {
        Map<Long, Boolean> results = new HashMap<>(caches.matches(audienceId, ref, users));
        Set<Long> missing = new LinkedHashSet<>(users);
        missing.removeAll(results.keySet());
        if (!missing.isEmpty()) {
            Map<Long, Boolean> computed = compute.apply(missing);
            caches.putMatches(audienceId, ref, computed);
            results.putAll(computed);
        }
        Set<Long> matched = new LinkedHashSet<>();
        users.forEach(u -> {
            if (Boolean.TRUE.equals(results.get(u))) {
                matched.add(u);
            }
        });
        return matched;
    }
}
