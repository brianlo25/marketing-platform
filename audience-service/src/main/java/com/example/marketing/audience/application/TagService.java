package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.audience.domain.port.ProfileChangeNotifier;
import com.example.marketing.audience.domain.tag.TagCategory;
import com.example.marketing.audience.domain.tag.TagDataType;
import com.example.marketing.audience.domain.tag.TagDefinition;
import com.example.marketing.audience.domain.tag.TagRepository.UserTagValue;
import com.example.marketing.audience.domain.tag.TagRepository;
import com.example.marketing.audience.domain.tag.TagSource;
import com.example.marketing.audience.domain.tag.TagStatus;
import com.example.marketing.audience.domain.tag.TagValues;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.security.AdminPrincipal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tag definitions and custom tag values (PRD AUD-001; docs/design/03-api.md section 2.1).
 */
@Service
public class TagService {

    public static final int MAX_VALUES_PER_BATCH = 1000;
    static final String RESOURCE_TYPE = "TAG";

    private final TagRepository tags;
    private final TagCatalogProvider catalog;
    private final IdGenerator idGenerator;
    private final AuditLogWriter auditLog;
    private final ProfileChangeNotifier changes;
    private final TransactionTemplate tx;

    public TagService(TagRepository tags, TagCatalogProvider catalog, IdGenerator idGenerator,
                      AuditLogWriter auditLog, ProfileChangeNotifier changes, TransactionTemplate tx) {
        this.tags = tags;
        this.catalog = catalog;
        this.idGenerator = idGenerator;
        this.auditLog = auditLog;
        this.changes = changes;
        this.tx = tx;
    }

    public List<TagDefinition> list(TagCategory category, TagStatus status) {
        return tags.findAll().stream()
                .filter(t -> category == null || t.category() == category)
                .filter(t -> status == null || t.status() == status)
                .toList();
    }

    public TagDefinition get(String code) {
        return tags.findByCode(code).orElseThrow(() -> new BizException(AudienceErrorCode.TAG_NOT_FOUND));
    }

    /**
     * Creates a custom attribute tag ({@code source = CUSTOM}).
     */
    public TagDefinition create(AdminPrincipal admin, String code, String name, String description,
                                TagDataType dataType, List<String> enumValues, boolean ordered) {
        if (code == null || !code.matches(TagDefinition.CODE_PATTERN)) {
            throw invalid("code", "must match " + TagDefinition.CODE_PATTERN);
        }
        requireName(name);
        if (dataType == null) {
            throw invalid("dataType", "is required");
        }
        List<String> options = enumValues == null ? List.of() : enumValues;
        if (dataType == TagDataType.ENUM) {
            validateOptions(options);
        } else if (!options.isEmpty() || ordered) {
            throw invalid("enumValues", "only ENUM tags have options and order");
        }
        TagDefinition tag = new TagDefinition(idGenerator.nextId(), code, name.trim(), description,
                TagCategory.ATTRIBUTE, dataType, options, ordered, TagSource.CUSTOM, false, TagStatus.ACTIVE, 0);
        tx.executeWithoutResult(status -> {
            if (!tags.insert(tag)) {
                throw new BizException(AudienceErrorCode.TAG_CODE_DUPLICATED);
            }
            auditLog.write(admin, "TAG_CREATE", RESOURCE_TYPE, code, Map.of("dataType", dataType.name()));
        });
        catalog.invalidate();
        return get(code);
    }

    /**
     * Changes name, description, ENUM options (append only) and status; built-in tags only name and description.
     */
    public TagDefinition update(AdminPrincipal admin, String code, String name, String description,
                                List<String> enumValues, TagStatus status) {
        TagDefinition tag = get(code);
        requireName(name);
        List<String> options = enumValues == null ? tag.enumValues() : enumValues;
        TagStatus newStatus = status == null ? tag.status() : status;
        if (tag.builtin() && (!options.equals(tag.enumValues()) || newStatus != tag.status())) {
            throw new BizException(AudienceErrorCode.BUILTIN_TAG_IMMUTABLE);
        }
        if (!options.equals(tag.enumValues())) {
            if (tag.dataType() != TagDataType.ENUM) {
                throw invalid("enumValues", "only ENUM tags have options");
            }
            validateOptions(options);
            if (options.size() < tag.enumValues().size()
                    || !options.subList(0, tag.enumValues().size()).equals(tag.enumValues())) {
                throw invalid("enumValues", "options can only be appended; existing options must keep their order");
            }
        }
        TagDefinition changed = tag.withChanges(name.trim(), description, options, newStatus);
        tx.executeWithoutResult(s -> {
            if (!tags.update(changed)) {
                throw new BizException(CommonErrorCode.VERSION_CONFLICT);
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("status", newStatus.name());
            detail.put("enumValues", options);
            auditLog.write(admin, "TAG_UPDATE", RESOURCE_TYPE, code, detail);
        });
        catalog.invalidate();
        return get(code);
    }

    /**
     * Writes custom tag values in one batch ({@code value == null} removes a user's value).
     *
     * @return number of values written or removed
     */
    public int writeValues(AdminPrincipal admin, String code, List<RawValue> values) {
        TagDefinition tag = get(code);
        if (tag.source() != TagSource.CUSTOM) {
            throw new BizException(AudienceErrorCode.BUILTIN_TAG_IMMUTABLE, "Only CUSTOM tag values can be written");
        }
        if (values == null || values.isEmpty()) {
            throw invalid("values", "must not be empty");
        }
        if (values.size() > MAX_VALUES_PER_BATCH) {
            throw new BizException(AudienceErrorCode.BATCH_SIZE_EXCEEDED,
                    "At most " + MAX_VALUES_PER_BATCH + " values per batch");
        }
        List<FieldViolation> violations = new ArrayList<>();
        List<UserTagValue> typed = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < values.size(); i++) {
            RawValue raw = values.get(i);
            if (raw == null || raw.userId() == null || raw.userId() <= 0) {
                violations.add(new FieldViolation("values[" + i + "].userId", "must be a positive user id"));
                continue;
            }
            if (!seen.add(raw.userId())) {
                violations.add(new FieldViolation("values[" + i + "].userId", "duplicated in this batch"));
                continue;
            }
            if (raw.value() == null) {
                typed.add(new UserTagValue(raw.userId(), null));
                continue;
            }
            Optional<Object> value = TagValues.convert(tag, raw.value());
            if (value.isEmpty()) {
                violations.add(new FieldViolation("values[" + i + "].value", "not a valid " + tag.dataType()
                        + (tag.dataType() == TagDataType.ENUM ? " option of " + tag.enumValues() : "")));
                continue;
            }
            typed.add(new UserTagValue(raw.userId(), value.get()));
        }
        if (!violations.isEmpty()) {
            throw new BizException(AudienceErrorCode.TAG_VALUE_INVALID, "Tag values are invalid", violations);
        }
        tx.executeWithoutResult(s -> {
            tags.writeValues(tag, typed);
            changes.changed(typed.stream().map(UserTagValue::userId).toList());
            auditLog.write(admin, "TAG_VALUES_WRITE", RESOURCE_TYPE, code, Map.of("count", typed.size()));
        });
        return typed.size();
    }

    private static void requireName(String name) {
        if (name == null || name.isBlank() || name.trim().length() > 100) {
            throw invalid("name", "is required (at most 100 characters)");
        }
    }

    private static void validateOptions(List<String> options) {
        if (options.isEmpty() || options.size() > 100) {
            throw invalid("enumValues", "ENUM tags need 1-100 options");
        }
        if (options.stream().anyMatch(o -> o == null || o.isBlank() || o.length() > TagValues.MAX_STRING_LENGTH)) {
            throw invalid("enumValues", "options must be non-blank (at most 255 characters)");
        }
        if (new HashSet<>(options).size() != options.size()) {
            throw invalid("enumValues", "options must be unique");
        }
    }

    private static BizException invalid(String field, String message) {
        return new BizException(CommonErrorCode.BAD_REQUEST, field + " " + message,
                List.of(new FieldViolation(field, message)));
    }

    /**
     * One entry of a custom value batch; {@code value} is a plain JSON value.
     */
    public record RawValue(Long userId, Object value) {
    }
}
