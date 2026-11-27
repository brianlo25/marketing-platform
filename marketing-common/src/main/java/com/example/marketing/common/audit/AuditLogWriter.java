package com.example.marketing.common.audit;

import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.trace.TraceIds;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.temporal.ChronoUnit;

/**
 * Records admin write operations (PRD CMP-009, 7.4.6). Call it inside the business transaction so the audit
 * record and the change commit together.
 */
public class AuditLogWriter {

    private final AuditLogMapper mapper;
    private final IdGenerator idGenerator;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AuditLogWriter(AuditLogMapper mapper, IdGenerator idGenerator, ObjectMapper objectMapper, Clock clock) {
        this.mapper = mapper;
        this.idGenerator = idGenerator;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * @param action       e.g. {@code CAMPAIGN_APPROVE}
     * @param resourceType e.g. {@code CAMPAIGN}
     * @param detail       change summary serialized as JSON; must not contain unmasked personal data
     */
    public void write(AdminPrincipal actor, String action, String resourceType, String resourceId, Object detail) {
        AuditLog log = new AuditLog();
        log.setId(idGenerator.nextId());
        log.setActorId(actor.adminId());
        log.setActorRole(actor.role().name());
        log.setAction(action);
        log.setResourceType(resourceType);
        log.setResourceId(resourceId);
        log.setDetail(toJson(detail));
        log.setTraceId(TraceIds.current());
        log.setCreatedAt(clock.instant().truncatedTo(ChronoUnit.MILLIS));
        mapper.insert(log);
    }

    private String toJson(Object detail) {
        try {
            return objectMapper.writeValueAsString(detail);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Audit detail is not serializable", e);
        }
    }
}
