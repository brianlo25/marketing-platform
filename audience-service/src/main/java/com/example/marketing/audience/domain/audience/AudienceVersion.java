package com.example.marketing.audience.domain.audience;

import com.example.marketing.audience.domain.rule.RawRuleNode;
import java.time.Instant;

/**
 * Immutable rule version (docs/design/02-erd.md section 2.6): inserted once, never updated or deleted.
 */
public record AudienceVersion(Long id, long audienceId, int versionNo, RawRuleNode ruleTree, int leafCount,
                              int depth, String createdBy, Instant createdAt) {
}
