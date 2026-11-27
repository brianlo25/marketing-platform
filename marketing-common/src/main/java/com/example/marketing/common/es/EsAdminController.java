package com.example.marketing.common.es;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Elasticsearch index administration (docs/design/03-api.md section 4). The gateway maps
 * {@code /api/v1/admin/es/{service}/**} to {@code /api/v1/admin/es/**} of the owning service.
 */
@Tag(name = "Admin: Elasticsearch indices")
@RestController
@RequestMapping("/api/v1/admin/es")
@RequireRole(Role.ADMIN)
public class EsAdminController {

    private final EsIndexManager indices;
    private final EsRebuildService rebuilds;
    private final ObjectProvider<AuditLogWriter> auditLog;

    public EsAdminController(EsIndexManager indices, EsRebuildService rebuilds,
                             ObjectProvider<AuditLogWriter> auditLog) {
        this.indices = indices;
        this.rebuilds = rebuilds;
        this.auditLog = auditLog;
    }

    @Operation(summary = "Indices of this service: physical indices, mapping version, document count")
    @GetMapping("/indices")
    public ApiResponse<List<EsIndexManager.IndexState>> list() {
        return ApiResponse.ok(indices.definitions().stream().map(d -> indices.state(d.alias())).toList());
    }

    @Operation(summary = "Rebuild an index from MySQL in the background")
    @PostMapping("/indices/{alias}/rebuild")
    public ApiResponse<JobView> rebuild(AdminPrincipal admin, @PathVariable String alias) {
        EsRebuildJob job = rebuilds.start(alias, admin);
        AuditLogWriter writer = auditLog.getIfAvailable();
        if (writer != null) {
            writer.write(admin, "ES_INDEX_REBUILD", "ES_INDEX", alias, Map.of("jobId", job.getId().toString()));
        }
        return ApiResponse.ok(JobView.of(job));
    }

    @Operation(summary = "Rebuild job progress")
    @GetMapping("/rebuild-jobs/{id}")
    public ApiResponse<JobView> job(@PathVariable long id) {
        return ApiResponse.ok(JobView.of(rebuilds.get(id)));
    }

    public record JobView(Long id, String indexAlias, String targetIndex, String status, long processed,
                          String errorMessage, String createdBy, Instant startedAt, Instant finishedAt) {

        static JobView of(EsRebuildJob job) {
            return new JobView(job.getId(), job.getIndexAlias(), job.getTargetIndex(), job.getStatus(),
                    job.getProcessed(), job.getErrorMessage(), job.getCreatedBy(), job.getStartedAt(),
                    job.getFinishedAt());
        }
    }
}
