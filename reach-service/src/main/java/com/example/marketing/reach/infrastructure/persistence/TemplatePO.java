package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.domain.template.TemplateStatus;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code message_template}; {@code variables} is a JSON array.
 */
@Getter
@Setter
public class TemplatePO {

    private Long id;
    private String name;
    private Channel channel;
    private String title;
    private String content;
    private String link;
    private String variables;
    private TemplateStatus status;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
