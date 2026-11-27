package com.example.marketing.common.audit;

import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code audit_log} (docs/design/02-erd.md section 1.9).
 */
@Getter
@Setter
public class AuditLog {

    private Long id;
    private String actorId;
    private String actorRole;
    private String action;
    private String resourceType;
    private String resourceId;
    /** JSON summary of the change. */
    private String detail;
    private String traceId;
    private Instant createdAt;
}
