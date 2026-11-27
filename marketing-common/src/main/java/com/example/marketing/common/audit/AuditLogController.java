package com.example.marketing.common.audit;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/v1/admin/audit-logs} (docs/design/03-api.md section 4). The gateway maps
 * {@code /api/v1/admin/audit-logs/{service}} to this path on the owning service.
 */
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@RequireRole(Role.ADMIN)
public class AuditLogController {

    private final AuditLogMapper mapper;
    private final ObjectMapper objectMapper;

    public AuditLogController(AuditLogMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public ApiResponse<PageResult<AuditLogView>> search(@RequestParam(required = false) String resourceType,
                                                        @RequestParam(required = false) String resourceId,
                                                        @RequestParam(required = false) String actorId,
                                                        @RequestParam(required = false) Integer page,
                                                        @RequestParam(required = false) Integer size) {
        PageQuery pageQuery = PageQuery.of(page, size);
        AuditLogQuery query = new AuditLogQuery(blankToNull(resourceType), blankToNull(resourceId),
                blankToNull(actorId));
        int total = mapper.count(query);
        List<AuditLogView> items = total == 0 ? List.of()
                : mapper.search(query, pageQuery.offset(), pageQuery.size()).stream().map(this::toView).toList();
        return ApiResponse.ok(new PageResult<>(items, total, pageQuery.page(), pageQuery.size()));
    }

    private AuditLogView toView(AuditLog log) {
        return new AuditLogView(log.getId(), log.getActorId(), log.getActorRole(), log.getAction(),
                log.getResourceType(), log.getResourceId(), parse(log.getDetail()), log.getTraceId(),
                log.getCreatedAt());
    }

    private JsonNode parse(String json) {
        try {
            return json == null ? null : objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            return objectMapper.getNodeFactory().textNode(json);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
