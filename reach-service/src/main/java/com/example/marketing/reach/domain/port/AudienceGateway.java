package com.example.marketing.reach.domain.port;

import com.example.marketing.reach.domain.task.AudienceLock;
import java.util.List;

/**
 * audience-service as seen by reach (docs/design/03-api.md section 2.4). Implementations throw
 * {@code BizException(AUDIENCE_INVALID)} when audience-service rejects a request and
 * {@code BizException(DEPENDENCY_UNAVAILABLE)} when it cannot be reached.
 */
public interface AudienceGateway {

    AudienceLock lock(long audienceId, long taskId);

    /** Best effort: a leftover reference only keeps the audience from being deleted. */
    void release(long audienceId, long taskId);

    /**
     * Which of {@code userIds} (at most 100) belong to the audience at the locked version or snapshot.
     */
    java.util.Set<Long> match(long audienceId, Integer versionNo, Long snapshotId, List<Long> userIds);

    /** One-off snapshot of a DYNAMIC audience at the locked version. */
    long createSnapshot(long audienceId, Integer versionNo);

    SnapshotState snapshot(long snapshotId);

    /**
     * Members after {@code after} (exclusive, {@code null} = from the start) in ascending order.
     */
    MemberPage members(long snapshotId, Long after, int size);

    /**
     * @param status {@code PENDING}, {@code RUNNING}, {@code COMPLETED} or {@code FAILED}
     */
    record SnapshotState(String status, int totalCount) {

        public boolean completed() {
            return "COMPLETED".equals(status);
        }

        public boolean failed() {
            return "FAILED".equals(status);
        }
    }

    /**
     * @param nextCursor {@code null} on the last page
     */
    record MemberPage(List<Long> userIds, Long nextCursor) {
    }
}
