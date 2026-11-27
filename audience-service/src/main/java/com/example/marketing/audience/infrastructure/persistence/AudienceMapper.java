package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.audience.AudienceStatus;
import com.example.marketing.audience.domain.audience.AudienceType;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/AudienceMapper.xml}.
 */
@Mapper
public interface AudienceMapper {

    AudiencePO findById(@Param("id") long id);

    int insert(AudiencePO audience);

    int update(@Param("a") AudiencePO audience, @Param("expectedVersion") int expectedVersion);

    /**
     * @param keyword LIKE pattern already escaped with {@code !}
     */
    List<AudiencePO> search(@Param("type") AudienceType type, @Param("status") AudienceStatus status,
                            @Param("keyword") String keyword, @Param("offset") int offset, @Param("limit") int limit);

    int count(@Param("type") AudienceType type, @Param("status") AudienceStatus status,
              @Param("keyword") String keyword);

    int insertVersion(AudienceVersionPO version);

    AudienceVersionPO findVersion(@Param("audienceId") long audienceId, @Param("versionNo") int versionNo);

    List<AudienceVersionPO> listVersions(@Param("audienceId") long audienceId);
}
