package com.example.marketing.common.audit;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

/**
 * Audit log item returned by the admin API.
 */
public record AuditLogView(Long id, String actorId, String actorRole, String action, String resourceType,
                           String resourceId, JsonNode detail, String traceId, Instant createdAt) {
}
