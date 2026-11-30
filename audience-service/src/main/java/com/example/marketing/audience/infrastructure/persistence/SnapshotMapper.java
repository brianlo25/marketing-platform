package com.example.marketing.audience.infrastructure.persistence;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/SnapshotMapper.xml}.
 */
@Mapper
public interface SnapshotMapper {

    int insert(SnapshotPO snapshot);

    SnapshotPO findById(@Param("id") long id);

    List<SnapshotPO> listByAudience(@Param("audienceId") long audienceId, @Param("limit") int limit);

    List<Long> findPendingIds(@Param("limit") int limit);

    int claim(@Param("id") long id, @Param("now") Instant now);

    int progress(@Param("id") long id, @Param("scannedUsers") int scannedUsers, @Param("totalCount") int totalCount,
                 @Param("now") Instant now);

    int complete(@Param("id") long id, @Param("totalCount") int totalCount, @Param("scannedUsers") int scannedUsers,
                 @Param("now") Instant now, @Param("expireAt") Instant expireAt);

    int fail(@Param("id") long id, @Param("errorMessage") String errorMessage, @Param("now") Instant now,
             @Param("expireAt") Instant expireAt);

    /** Plain read; the update below re-checks the conditions by primary key. */
    List<Long> findStaleImportIds(@Param("before") Instant before, @Param("limit") int limit);

    int failStaleImport(@Param("id") long id, @Param("before") Instant before, @Param("now") Instant now,
                        @Param("expireAt") Instant expireAt);

    /** Plain read; the update below re-checks the conditions by primary key. */
    List<Long> findStaleRunningIds(@Param("before") Instant before, @Param("limit") int limit);

    int resetStale(@Param("id") long id, @Param("before") Instant before, @Param("now") Instant now);

    /**
     * {@code INSERT IGNORE} on {@code uk_snapshot_user}; callers keep batches at most 500 rows.
     */
    int insertMembers(@Param("members") List<MemberRow> members);

    int deleteMembers(@Param("snapshotId") long snapshotId, @Param("limit") int limit);

    List<Long> findMembers(@Param("snapshotId") long snapshotId, @Param("userIds") Collection<Long> userIds);

    List<Long> members(@Param("snapshotId") long snapshotId, @Param("afterUserId") long afterUserId,
                       @Param("limit") int limit);

    List<SnapshotPO> findExpired(@Param("now") Instant now, @Param("limit") int limit);

    int delete(@Param("id") long id);

    record MemberRow(long id, long snapshotId, long userId) {
    }
}
