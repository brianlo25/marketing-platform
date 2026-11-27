package com.example.marketing.reach.infrastructure.remote;

import com.example.marketing.api.audience.AudienceReferenceClient;
import com.example.marketing.api.audience.AudienceReferenceRequest;
import com.example.marketing.api.audience.AudienceReferenceResponse;
import com.example.marketing.api.audience.AudienceSnapshotClient;
import com.example.marketing.api.audience.SnapshotCreateRequest;
import com.example.marketing.api.audience.SnapshotStatusResponse;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.port.AudienceGateway;
import com.example.marketing.reach.domain.task.AudienceLock;
import feign.FeignException;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.stereotype.Component;

/**
 * audience-service through Feign with a circuit breaker (docs/design/01-architecture.md section 5). A 4xx answer
 * (audience missing, disabled, no completed snapshot) is {@code AUDIENCE_INVALID} and does not count as a
 * circuit-breaker failure; unavailability is {@code DEPENDENCY_UNAVAILABLE}.
 */
@Component
public class FeignAudienceGateway implements AudienceGateway {

    static final String CIRCUIT_BREAKER = "audience";
    private static final Logger log = LoggerFactory.getLogger(FeignAudienceGateway.class);

    private final AudienceReferenceClient references;
    private final AudienceSnapshotClient snapshots;
    private final com.example.marketing.api.audience.AudienceMatchClient matcher;
    private final CircuitBreaker circuitBreaker;

    public FeignAudienceGateway(AudienceReferenceClient references, AudienceSnapshotClient snapshots,
                                com.example.marketing.api.audience.AudienceMatchClient matcher,
                                CircuitBreakerFactory<?, ?> circuitBreakers) {
        this.references = references;
        this.snapshots = snapshots;
        this.matcher = matcher;
        this.circuitBreaker = circuitBreakers.create(CIRCUIT_BREAKER);
    }

    @Override
    public java.util.Set<Long> match(long audienceId, Integer versionNo, Long snapshotId, List<Long> userIds) {
        var data = call("match audience", () -> matcher.match(new com.example.marketing.api.audience
                .AudienceMatchRequest(audienceId, versionNo, snapshotId, userIds)));
        return data.matchedUserIds() == null ? java.util.Set.of() : java.util.Set.copyOf(data.matchedUserIds());
    }

    @Override
    public AudienceLock lock(long audienceId, long taskId) {
        AudienceReferenceResponse data = call("lock audience", () -> references.lock(audienceId,
                new AudienceReferenceRequest(AudienceReferenceRequest.REF_TYPE_REACH_TASK, taskId)));
        return new AudienceLock(data.audienceType(), data.versionNo(), data.snapshotId());
    }

    @Override
    public void release(long audienceId, long taskId) {
        try {
            circuitBreaker.run(() -> references.release(audienceId, AudienceReferenceRequest.REF_TYPE_REACH_TASK,
                    taskId), error -> {
                        throw new IllegalStateException("release failed", error);
                    });
        } catch (RuntimeException e) {
            log.warn("Cannot release audience {} of task {}", audienceId, taskId, e);
        }
    }

    @Override
    public long createSnapshot(long audienceId, Integer versionNo) {
        SnapshotStatusResponse data = call("create snapshot",
                () -> snapshots.create(new SnapshotCreateRequest(audienceId, versionNo, "TASK")));
        return data.snapshotId();
    }

    @Override
    public SnapshotState snapshot(long snapshotId) {
        SnapshotStatusResponse data = call("read snapshot", () -> snapshots.get(snapshotId));
        return new SnapshotState(data.status(), data.totalCount());
    }

    @Override
    public MemberPage members(long snapshotId, Long after, int size) {
        CursorPage<Long> page = call("read snapshot members",
                () -> snapshots.members(snapshotId, after == null ? null : after.toString(), size));
        return new MemberPage(page.items(), page.nextCursor() == null ? null : Long.parseLong(page.nextCursor()));
    }

    private <T> T call(String action, Supplier<ApiResponse<T>> request) {
        Answer<T> answer = circuitBreaker.run(() -> {
            try {
                return new Answer<>(request.get(), null);
            } catch (FeignException.FeignClientException rejected) {
                return new Answer<T>(null, rejected);
            }
        }, error -> {
            throw new BizException(ReachErrorCode.DEPENDENCY_UNAVAILABLE,
                    "audience-service is unavailable (" + action + ")", null, error);
        });
        if (answer.rejected() != null) {
            String reason = answer.rejected().contentUTF8();
            throw new BizException(ReachErrorCode.AUDIENCE_INVALID, "Audience cannot be used: " + reason,
                    List.of(new FieldViolation("audienceId", reason)));
        }
        if (answer.response() == null || answer.response().code() != 0 || answer.response().data() == null) {
            throw new BizException(ReachErrorCode.DEPENDENCY_UNAVAILABLE, "Unexpected audience-service answer");
        }
        return answer.response().data();
    }

    private record Answer<T>(ApiResponse<T> response, FeignException rejected) {
    }
}
