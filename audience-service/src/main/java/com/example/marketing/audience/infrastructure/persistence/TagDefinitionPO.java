package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.tag.TagCategory;
import com.example.marketing.audience.domain.tag.TagDataType;
import com.example.marketing.audience.domain.tag.TagSource;
import com.example.marketing.audience.domain.tag.TagStatus;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code tag_definition}.
 */
@Getter
@Setter
public class TagDefinitionPO {

    private Long id;
    private String code;
    private String name;
    private String description;
    private TagCategory category;
    private TagDataType dataType;
    /** JSON array */
    private String enumValues;
    private boolean ordered;
    private TagSource source;
    private boolean builtin;
    private TagStatus status;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
