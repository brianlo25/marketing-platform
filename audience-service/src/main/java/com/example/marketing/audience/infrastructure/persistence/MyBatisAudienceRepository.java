package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.audience.Audience;
import com.example.marketing.audience.domain.audience.AudienceRepository;
import com.example.marketing.audience.domain.audience.AudienceVersion;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link AudienceRepository}.
 */
@Repository
public class MyBatisAudienceRepository implements AudienceRepository {

    private final AudienceMapper mapper;
    private final AudiencePersistenceConverter converter;
    private final RuleTreeJson ruleTreeJson;

    public MyBatisAudienceRepository(AudienceMapper mapper, AudiencePersistenceConverter converter,
                                     RuleTreeJson ruleTreeJson) {
        this.mapper = mapper;
        this.converter = converter;
        this.ruleTreeJson = ruleTreeJson;
    }

    @Override
    public Optional<Audience> findById(long id) {
        return Optional.ofNullable(mapper.findById(id)).map(converter::toDomain);
    }

    @Override
    public void insert(Audience audience) {
        mapper.insert(converter.toPO(audience));
    }

    @Override
    public boolean update(Audience audience, int expectedVersion) {
        return mapper.update(converter.toPO(audience), expectedVersion) == 1;
    }

    @Override
    public List<Audience> search(AudienceQuery query, int offset, int limit) {
        return mapper.search(query.type(), query.status(), likePattern(query.keyword()), offset, limit).stream()
                .map(converter::toDomain).toList();
    }

    @Override
    public int count(AudienceQuery query) {
        return mapper.count(query.type(), query.status(), likePattern(query.keyword()));
    }

    @Override
    public void insertVersion(AudienceVersion version) {
        AudienceVersionPO po = new AudienceVersionPO();
        po.setId(version.id());
        po.setAudienceId(version.audienceId());
        po.setVersionNo(version.versionNo());
        po.setRuleTree(ruleTreeJson.write(version.ruleTree()));
        po.setLeafCount(version.leafCount());
        po.setDepth(version.depth());
        po.setCreatedBy(version.createdBy());
        po.setCreatedAt(version.createdAt());
        mapper.insertVersion(po);
    }

    @Override
    public Optional<AudienceVersion> findVersion(long audienceId, int versionNo) {
        return Optional.ofNullable(mapper.findVersion(audienceId, versionNo)).map(this::toDomain);
    }

    @Override
    public List<AudienceVersion> listVersions(long audienceId) {
        return mapper.listVersions(audienceId).stream().map(this::toDomain).toList();
    }

    private AudienceVersion toDomain(AudienceVersionPO po) {
        return new AudienceVersion(po.getId(), po.getAudienceId(), po.getVersionNo(),
                ruleTreeJson.read(po.getRuleTree()), po.getLeafCount(), po.getDepth(), po.getCreatedBy(),
                po.getCreatedAt());
    }

    /**
     * {@code %keyword%} with LIKE wildcards escaped by {@code !}.
     */
    static String likePattern(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String escaped = keyword.trim().replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }
}
