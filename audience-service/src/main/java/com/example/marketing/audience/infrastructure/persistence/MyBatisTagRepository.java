package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.tag.TagDefinition;
import com.example.marketing.audience.domain.tag.TagRepository;
import com.example.marketing.common.id.IdGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link TagRepository}; ENUM options are stored as a JSON array.
 */
@Repository
public class MyBatisTagRepository implements TagRepository {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final TagMapper mapper;
    private final ObjectMapper objectMapper;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public MyBatisTagRepository(TagMapper mapper, ObjectMapper objectMapper, IdGenerator idGenerator, Clock clock) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Override
    public List<TagDefinition> findAll() {
        return mapper.findAll().stream().map(this::toDomain).toList();
    }

    @Override
    public Optional<TagDefinition> findByCode(String code) {
        return Optional.ofNullable(mapper.findByCode(code)).map(this::toDomain);
    }

    @Override
    public boolean insert(TagDefinition tag) {
        try {
            mapper.insert(toPO(tag));
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public boolean update(TagDefinition tag) {
        return mapper.update(toPO(tag)) == 1;
    }

    @Override
    public void writeValues(TagDefinition tag, List<UserTagValue> values) {
        Instant now = now();
        List<UserTagValuePO> upserts = new ArrayList<>();
        List<Long> removals = new ArrayList<>();
        for (UserTagValue value : values) {
            if (value.value() == null) {
                removals.add(value.userId());
                continue;
            }
            UserTagValuePO po = new UserTagValuePO();
            po.setId(idGenerator.nextId());
            po.setUserId(value.userId());
            po.setTagCode(tag.code());
            switch (tag.dataType()) {
                case STRING, ENUM -> po.setValueString((String) value.value());
                case NUMBER -> po.setValueNumber((BigDecimal) value.value());
                case BOOLEAN -> po.setValueBool((Boolean) value.value());
                case DATE -> po.setValueDate((LocalDate) value.value());
            }
            po.setCreatedAt(now);
            po.setUpdatedAt(now);
            upserts.add(po);
        }
        if (!upserts.isEmpty()) {
            mapper.upsertValues(upserts);
        }
        if (!removals.isEmpty()) {
            mapper.deleteValues(tag.code(), removals);
        }
    }

    private TagDefinition toDomain(TagDefinitionPO po) {
        List<String> enumValues;
        try {
            enumValues = po.getEnumValues() == null ? List.of() : objectMapper.readValue(po.getEnumValues(), STRING_LIST);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable enum_values of tag " + po.getCode(), e);
        }
        return new TagDefinition(po.getId(), po.getCode(), po.getName(), po.getDescription(), po.getCategory(),
                po.getDataType(), enumValues, po.isOrdered(), po.getSource(), po.isBuiltin(), po.getStatus(),
                po.getVersion());
    }

    private TagDefinitionPO toPO(TagDefinition tag) {
        Instant now = now();
        TagDefinitionPO po = new TagDefinitionPO();
        po.setId(tag.id());
        po.setCode(tag.code());
        po.setName(tag.name());
        po.setDescription(tag.description());
        po.setCategory(tag.category());
        po.setDataType(tag.dataType());
        try {
            po.setEnumValues(tag.enumValues().isEmpty() ? null : objectMapper.writeValueAsString(tag.enumValues()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        po.setOrdered(tag.ordered());
        po.setSource(tag.source());
        po.setBuiltin(tag.builtin());
        po.setStatus(tag.status());
        po.setCreatedAt(now);
        po.setUpdatedAt(now);
        po.setVersion(tag.version());
        return po;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
