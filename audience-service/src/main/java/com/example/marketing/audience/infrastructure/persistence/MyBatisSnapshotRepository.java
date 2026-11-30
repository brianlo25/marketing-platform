package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.snapshot.Snapshot;
import com.example.marketing.audience.domain.snapshot.SnapshotRepository;
import com.example.marketing.audience.infrastructure.persistence.SnapshotMapper.MemberRow;
import com.example.marketing.common.id.IdGenerator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link SnapshotRepository}; member inserts are batched by 500
 * (docs/design/01-architecture.md section 3.5).
 */
@Repository
public class MyBatisSnapshotRepository implements SnapshotRepository {

    static final int MEMBER_BATCH = 500;
    /** Stale snapshots handled per sweep; more are picked up by the next run (every 5 seconds). */
    static final int STALE_SWEEP_LIMIT = 100;
    private static final int ERROR_MESSAGE_MAX = 1000;

    private final SnapshotMapper mapper;
    private final AudiencePersistenceConverter converter;
    private final IdGenerator idGenerator;

    public MyBatisSnapshotRepository(SnapshotMapper mapper, AudiencePersistenceConverter converter,
                                     IdGenerator idGenerator) {
        this.mapper = mapper;
        this.converter = converter;
        this.idGenerator = idGenerator;
    }

    @Override
    public void insert(Snapshot snapshot) {
        mapper.insert(converter.toPO(snapshot));
    }

    @Override
    public Optional<Snapshot> findById(long id) {
        return Optional.ofNullable(mapper.findById(id)).map(converter::toDomain);
    }

    @Override
    public List<Snapshot> listByAudience(long audienceId, int limit) {
        return mapper.listByAudience(audienceId, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public List<Long> findPendingIds(int limit) {
        return mapper.findPendingIds(limit);
    }

    @Override
    public boolean claim(long id, Instant now) {
        return mapper.claim(id, now) == 1;
    }

    @Override
    public void progress(long id, int scannedUsers, int totalCount, Instant now) {
        mapper.progress(id, scannedUsers, totalCount, now);
    }

    @Override
    public boolean complete(long id, int totalCount, int scannedUsers, Instant now, Instant expireAt) {
        return mapper.complete(id, totalCount, scannedUsers, now, expireAt) == 1;
    }

    @Override
    public void fail(long id, String errorMessage, Instant now, Instant expireAt) {
        String message = errorMessage == null ? null
                : errorMessage.substring(0, Math.min(errorMessage.length(), ERROR_MESSAGE_MAX));
        mapper.fail(id, message, now, expireAt);
    }

    @Override
    public int resetStale(Instant before, Instant now) {
        // by primary key, one row at a time: see SnapshotMapper.xml (no range lock on the status index)
        int reset = 0;
        for (Long id : mapper.findStaleRunningIds(before, STALE_SWEEP_LIMIT)) {
            reset += mapper.resetStale(id, before, now);
        }
        return reset;
    }

    @Override
    public int failStaleImports(Instant before, Instant now, Instant expireAt) {
        int failed = 0;
        for (Long id : mapper.findStaleImportIds(before, STALE_SWEEP_LIMIT)) {
            failed += mapper.failStaleImport(id, before, now, expireAt);
        }
        return failed;
    }

    @Override
    public void insertMembers(long snapshotId, Collection<Long> userIds) {
        List<MemberRow> batch = new ArrayList<>(MEMBER_BATCH);
        for (Long userId : userIds) {
            batch.add(new MemberRow(idGenerator.nextId(), snapshotId, userId));
            if (batch.size() == MEMBER_BATCH) {
                mapper.insertMembers(batch);
                batch = new ArrayList<>(MEMBER_BATCH);
            }
        }
        if (!batch.isEmpty()) {
            mapper.insertMembers(batch);
        }
    }

    @Override
    public int deleteMembers(long snapshotId, int limit) {
        return mapper.deleteMembers(snapshotId, limit);
    }

    @Override
    public Set<Long> findMembers(long snapshotId, Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(mapper.findMembers(snapshotId, userIds));
    }

    @Override
    public List<Long> members(long snapshotId, long afterUserId, int limit) {
        return mapper.members(snapshotId, afterUserId, limit);
    }

    @Override
    public List<Snapshot> findExpired(Instant now, int limit) {
        return mapper.findExpired(now, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public void delete(long id) {
        mapper.delete(id);
    }
}
