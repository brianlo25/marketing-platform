package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.sync.UserSyncJob;
import com.example.marketing.audience.domain.sync.UserSyncJobRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link UserSyncJobRepository}.
 */
@Repository
public class MyBatisUserSyncJobRepository implements UserSyncJobRepository {

    private static final int ERROR_MESSAGE_MAX = 1000;

    private final UserSyncJobMapper mapper;
    private final AudiencePersistenceConverter converter;

    public MyBatisUserSyncJobRepository(UserSyncJobMapper mapper, AudiencePersistenceConverter converter) {
        this.mapper = mapper;
        this.converter = converter;
    }

    @Override
    public void insert(UserSyncJob job) {
        mapper.insert(converter.toPO(job));
    }

    @Override
    public Optional<UserSyncJob> findById(long id) {
        return Optional.ofNullable(mapper.findById(id)).map(converter::toDomain);
    }

    @Override
    public List<UserSyncJob> findUnfinished() {
        return mapper.findUnfinished().stream().map(converter::toDomain).toList();
    }

    @Override
    public boolean claim(long id, Instant staleBefore, Instant now) {
        return mapper.claim(id, staleBefore, now) == 1;
    }

    @Override
    public void progress(long id, long cursorId, int syncedCount, Instant now) {
        mapper.progress(id, cursorId, syncedCount, now);
    }

    @Override
    public void finish(long id, String status, String errorMessage, Instant now) {
        String message = errorMessage == null ? null
                : errorMessage.substring(0, Math.min(errorMessage.length(), ERROR_MESSAGE_MAX));
        mapper.finish(id, status, message, now);
    }
}
