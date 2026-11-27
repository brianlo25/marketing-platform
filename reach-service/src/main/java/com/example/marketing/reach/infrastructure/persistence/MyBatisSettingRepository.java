package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.reach.domain.setting.SettingRepository;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link SettingRepository}; defaults are seeded by Flyway {@code V2}.
 */
@Repository
public class MyBatisSettingRepository implements SettingRepository {

    private final SettingMapper mapper;
    private final IdGenerator idGenerator;

    public MyBatisSettingRepository(SettingMapper mapper, IdGenerator idGenerator) {
        this.mapper = mapper;
        this.idGenerator = idGenerator;
    }

    @Override
    public Optional<String> find(String key) {
        return Optional.ofNullable(mapper.find(key));
    }

    @Override
    public void save(String key, String json, String updatedBy, Instant now) {
        mapper.upsert(idGenerator.nextId(), key, json, updatedBy, now);
    }
}
