package com.example.marketing.api.audience;

import java.util.List;

/**
 * Body of {@code POST /internal/v1/audiences/match}: which of {@code userIds} (at most 100) belong to the audience,
 * judged by the given version, the given snapshot, or (neither) the audience's current version / latest snapshot.
 */
public record AudienceMatchRequest(Long audienceId, Integer versionNo, Long snapshotId, List<Long> userIds) {

    public static final int MAX_USERS = 100;
}
