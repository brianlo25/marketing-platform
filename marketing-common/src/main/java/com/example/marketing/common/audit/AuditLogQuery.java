package com.example.marketing.common.audit;

/**
 * Filters of the audit log query; {@code null} means no filter.
 */
public record AuditLogQuery(String resourceType, String resourceId, String actorId) {
}
