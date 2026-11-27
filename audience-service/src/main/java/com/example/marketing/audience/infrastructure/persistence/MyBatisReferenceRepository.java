package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.reference.AudienceReference;
import com.example.marketing.audience.domain.reference.ReferenceRepository;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link ReferenceRepository}.
 */
@Repository
public class MyBatisReferenceRepository implements ReferenceRepository {

    private final ReferenceMapper mapper;
    private final AudiencePersistenceConverter converter;

    public MyBatisReferenceRepository(ReferenceMapper mapper, AudiencePersistenceConverter converter) {
        this.mapper = mapper;
        this.converter = converter;
    }

    @Override
    public void upsert(AudienceReference reference) {
        mapper.upsert(converter.toPO(reference));
    }

    @Override
    public boolean release(long audienceId, String refType, long refId, Instant now) {
        return mapper.release(audienceId, refType, refId, now) == 1;
    }

    @Override
    public int countActive(long audienceId) {
        return mapper.countActive(audienceId);
    }

    @Override
    public List<AudienceReference> listByAudience(long audienceId) {
        return mapper.listByAudience(audienceId).stream().map(converter::toDomain).toList();
    }

    @Override
    public boolean isSnapshotReferenced(long snapshotId) {
        return mapper.countActiveBySnapshot(snapshotId) > 0;
    }
}
