package com.example.marketing.audience.interfaces.dto;

import com.example.marketing.audience.application.AudienceService.Detail;
import com.example.marketing.audience.domain.audience.Audience;
import com.example.marketing.audience.domain.audience.AudienceVersion;
import com.example.marketing.audience.domain.reference.AudienceReference;
import com.example.marketing.audience.domain.snapshot.Snapshot;
import com.example.marketing.audience.domain.sync.UserSyncJob;
import com.example.marketing.audience.domain.tag.Operator;
import com.example.marketing.audience.domain.tag.TagCategory;
import com.example.marketing.audience.domain.tag.TagDefinition;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.AudienceDetailResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.AudienceResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.ReferenceResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.SnapshotResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.SyncJobResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.TagResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.VersionResponse;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * Domain → DTO conversion for the web layer.
 */
@Mapper
public interface AudienceDtoMapper {

    @Mapping(target = "operators", expression = "java(operators(tag))")
    TagResponse toResponse(TagDefinition tag);

    AudienceResponse toResponse(Audience audience);

    VersionResponse toResponse(AudienceVersion version);

    SnapshotResponse toResponse(Snapshot snapshot);

    ReferenceResponse toResponse(AudienceReference reference);

    @Mapping(target = "cursor", source = "cursorId")
    SyncJobResponse toResponse(UserSyncJob job);

    default AudienceDetailResponse toResponse(Detail detail) {
        return new AudienceDetailResponse(toResponse(detail.audience()),
                detail.currentVersion() == null ? null : detail.currentVersion().ruleTree(),
                detail.latestSnapshot() == null ? null : toResponse(detail.latestSnapshot()),
                detail.activeReferences());
    }

    default List<String> operators(TagDefinition tag) {
        return (tag.category() == TagCategory.BEHAVIOR ? Operator.allowedForBehavior()
                : Operator.allowedFor(tag.dataType(), tag.ordered())).stream().map(Enum::name).toList();
    }
}
