package com.example.marketing.reach.interfaces.web.admin;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import com.example.marketing.reach.application.ReportService;
import com.example.marketing.reach.application.TaskService;
import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.ReachRecord;
import com.example.marketing.reach.domain.message.SkipReason;
import com.example.marketing.reach.domain.message.TaskReport;
import com.example.marketing.reach.domain.port.ReachRecordSearch;
import com.example.marketing.reach.domain.task.TaskStatus;
import com.example.marketing.reach.domain.task.TaskType;
import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.interfaces.dto.ReachDtoMapper;
import com.example.marketing.reach.interfaces.dto.ReachDtos.ProgressResponse;
import com.example.marketing.reach.interfaces.dto.ReachDtos.TaskRequest;
import com.example.marketing.reach.interfaces.dto.ReachDtos.TaskResponse;
import com.example.marketing.reach.interfaces.dto.ReachDtos.TaskUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reach tasks, progress, report and details (docs/design/03-api.md section 3.2).
 */
@Tag(name = "Admin: reach tasks")
@RestController
@RequestMapping("/api/v1/admin")
@RequireRole(Role.OPERATOR)
public class AdminTaskController {

    private final TaskService tasks;
    private final ReportService reports;
    private final ReachDtoMapper mapper;

    public AdminTaskController(TaskService tasks, ReportService reports, ReachDtoMapper mapper) {
        this.tasks = tasks;
        this.reports = reports;
        this.mapper = mapper;
    }

    @Operation(summary = "Create a draft task", description = "SCHEDULED tasks in M4 (EVENT from M5).")
    @PostMapping("/reach-tasks")
    public ApiResponse<TaskResponse> create(AdminPrincipal admin, @Valid @RequestBody TaskRequest request) {
        return ApiResponse.ok(mapper.toResponse(tasks.create(admin, mapper.toDraft(request))));
    }

    @PutMapping("/reach-tasks/{id}")
    public ApiResponse<TaskResponse> update(AdminPrincipal admin, @PathVariable long id,
                                            @Valid @RequestBody TaskUpdateRequest request) {
        return ApiResponse.ok(mapper.toResponse(tasks.update(admin, id, request.version(),
                mapper.toDraft(request.task()))));
    }

    @GetMapping("/reach-tasks/{id}")
    public ApiResponse<TaskResponse> get(@PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(tasks.get(id)));
    }

    @GetMapping("/reach-tasks")
    public ApiResponse<PageResult<TaskResponse>> search(@RequestParam(required = false) TaskType taskType,
                                                       @RequestParam(required = false) TaskStatus status,
                                                       @RequestParam(required = false) Channel channel,
                                                       @RequestParam(required = false) Integer page,
                                                       @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(tasks.search(taskType, status, channel, PageQuery.of(page, size))
                .map(mapper::toResponse));
    }

    @DeleteMapping("/reach-tasks/{id}")
    public ApiResponse<Void> delete(AdminPrincipal admin, @PathVariable long id) {
        tasks.delete(admin, id);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "DRAFT → SCHEDULED", description = "Locks the audience; 30012 when scheduleAt is less "
            + "than 1 minute away, 30016 when the audience cannot be used, 30040 when audience-service is down.")
    @PostMapping("/reach-tasks/{id}/schedule")
    public ApiResponse<TaskResponse> schedule(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(tasks.schedule(admin, id)));
    }

    @Operation(summary = "Event task: DRAFT → ACTIVE", description = "Locks the audience filter, if any.")
    @PostMapping("/reach-tasks/{id}/activate")
    public ApiResponse<TaskResponse> activate(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(tasks.activate(admin, id)));
    }

    @Operation(summary = "Event task: ACTIVE / PAUSED → ENDED")
    @PostMapping("/reach-tasks/{id}/end")
    public ApiResponse<TaskResponse> end(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(tasks.end(admin, id)));
    }

    @PostMapping("/reach-tasks/{id}/pause")
    public ApiResponse<TaskResponse> pause(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(tasks.pause(admin, id)));
    }

    @PostMapping("/reach-tasks/{id}/resume")
    public ApiResponse<TaskResponse> resume(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(tasks.resume(admin, id)));
    }

    @Operation(summary = "Cancel", description = "Messages not sent yet become SKIPPED(TASK_CANCELLED).")
    @PostMapping("/reach-tasks/{id}/cancel")
    public ApiResponse<TaskResponse> cancel(AdminPrincipal admin, @PathVariable long id) {
        return ApiResponse.ok(mapper.toResponse(tasks.cancel(admin, id)));
    }

    @Operation(summary = "Execution and shard progress", description = "data is null before the task starts.")
    @GetMapping("/reach-tasks/{id}/executions")
    public ApiResponse<ProgressResponse> executions(@PathVariable long id) {
        return ApiResponse.ok(tasks.progress(id).map(p -> new ProgressResponse(p.execution().getId(),
                p.execution().getStatus(), p.execution().getSnapshotId(), p.execution().getTargetCount(),
                p.execution().getShardTotal(), p.execution().getShardDone(), p.execution().isDispatchFinished(),
                p.shards(), p.execution().getErrorMessage(), p.execution().getStartedAt(),
                p.execution().getFinishedAt())).orElse(null));
    }

    @Operation(summary = "Task report", description = "Aggregated from the messages, cached 30 seconds.")
    @GetMapping("/reach-tasks/{id}/report")
    public ApiResponse<TaskReport> report(@PathVariable long id) {
        return ApiResponse.ok(reports.report(id));
    }

    @Operation(summary = "Messages of a task", description = "Elasticsearch, newest first; MySQL fallback.")
    @GetMapping("/reach-tasks/{id}/messages")
    public ApiResponse<CursorPage<ReachRecord>> messages(@PathVariable long id,
                                                         @RequestParam(required = false) MessageStatus status,
                                                         @RequestParam(required = false) SkipReason skipReason,
                                                         @RequestParam(required = false) Long userId,
                                                         @RequestParam(required = false) Channel channel,
                                                         @RequestParam(required = false) Instant from,
                                                         @RequestParam(required = false) Instant to,
                                                         @RequestParam(required = false) String cursor,
                                                         @RequestParam(required = false) Integer size) {
        tasks.get(id);
        return ApiResponse.ok(reports.records(new ReachRecordSearch.Query(id, userId, channel, status, skipReason,
                from, to, cursor, size == null ? 20 : size)));
    }

    @Operation(summary = "Outcome summary by channel or business day (Elasticsearch aggregation)",
            description = "from / to are business days (Asia/Taipei). Without Elasticsearch only one task can be "
                    + "summarized (MySQL); otherwise 30040.")
    @GetMapping("/reach-records/summary")
    public ApiResponse<java.util.List<com.example.marketing.reach.domain.port.ReachRecordSummary.Row>> summary(
            @RequestParam(required = false) Long taskId, @RequestParam(required = false) Channel channel,
            @RequestParam(required = false) java.time.LocalDate from,
            @RequestParam(required = false) java.time.LocalDate to,
            @RequestParam(defaultValue = "CHANNEL")
            com.example.marketing.reach.domain.port.ReachRecordSummary.GroupBy groupBy) {
        return ApiResponse.ok(reports.summary(new com.example.marketing.reach.domain.port.ReachRecordSummary.Query(
                taskId, channel, from, to, groupBy)));
    }

    @Operation(summary = "Reach records across tasks (Elasticsearch)")
    @GetMapping("/reach-records")
    public ApiResponse<CursorPage<ReachRecord>> records(@RequestParam(required = false) Long taskId,
                                                        @RequestParam(required = false) Long userId,
                                                        @RequestParam(required = false) Channel channel,
                                                        @RequestParam(required = false) MessageStatus status,
                                                        @RequestParam(required = false) SkipReason skipReason,
                                                        @RequestParam(required = false) Instant from,
                                                        @RequestParam(required = false) Instant to,
                                                        @RequestParam(required = false) String cursor,
                                                        @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(reports.records(new ReachRecordSearch.Query(taskId, userId, channel, status,
                skipReason, from, to, cursor, size == null ? 20 : size)));
    }
}
