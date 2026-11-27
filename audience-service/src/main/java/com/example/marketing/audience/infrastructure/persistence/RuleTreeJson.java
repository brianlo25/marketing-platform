package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.rule.RawRuleNode;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/**
 * JSON form of a rule tree as stored in {@code audience_version.rule_tree} (docs/design/03-api.md section 2.3);
 * absent fields are left out.
 */
@Component
public class RuleTreeJson {

    private final ObjectMapper mapper;

    public RuleTreeJson(ObjectMapper objectMapper) {
        this.mapper = objectMapper.copy().setSerializationInclusion(JsonInclude.Include.NON_NULL);
    }

    public String write(RawRuleNode tree) {
        try {
            return mapper.writeValueAsString(tree);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write rule tree", e);
        }
    }

    public RawRuleNode read(String json) {
        try {
            return mapper.readValue(json, RawRuleNode.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable stored rule tree", e);
        }
    }
}
