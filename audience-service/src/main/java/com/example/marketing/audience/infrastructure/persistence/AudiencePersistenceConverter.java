package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.audience.Audience;
import com.example.marketing.audience.domain.reference.AudienceReference;
import com.example.marketing.audience.domain.snapshot.Snapshot;
import com.example.marketing.audience.domain.sync.UserSyncJob;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * PO ↔ domain conversion for audiences, snapshots, references and sync jobs.
 */
@Mapper
public interface AudiencePersistenceConverter {

    Audience toDomain(AudiencePO po);

    AudiencePO toPO(Audience audience);

    Snapshot toDomain(SnapshotPO po);

    @Mapping(target = "updatedAt", source = "createdAt")
    SnapshotPO toPO(Snapshot snapshot);

    AudienceReference toDomain(ReferencePO po);

    ReferencePO toPO(AudienceReference reference);

    UserSyncJob toDomain(UserSyncJobPO po);

    @Mapping(target = "updatedAt", source = "createdAt")
    UserSyncJobPO toPO(UserSyncJob job);
}
