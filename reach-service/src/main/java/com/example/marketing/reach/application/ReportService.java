package com.example.marketing.reach.application;

import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.error.BizException;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.execution.Execution;
import com.example.marketing.reach.domain.execution.ExecutionRepository;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.ReachRecord;
import com.example.marketing.reach.domain.message.TaskReport;
import com.example.marketing.reach.domain.port.ReachCaches;
import com.example.marketing.reach.domain.port.ReachRecordSearch;
import com.example.marketing.reach.domain.port.ReachRecordSearch.Query;
import com.example.marketing.reach.domain.task.TaskRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Task report and message details (PRD RCH-011, RCH-027). The report is aggregated from {@code reach_message}
 * and cached 30 seconds; details come from {@code mkt_reach_record} and fall back to MySQL (task, status, skip
 * reason, user; id cursor) when Elasticsearch is unavailable.
 */
@Service
public class ReportService {

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);

    private final TaskRepository tasks;
    private final ExecutionRepository executions;
    private final MessageRepository messages;
    private final com.example.marketing.reach.domain.message.ConversionRepository conversions;
    private final ReachRecordSearch search;
    private final com.example.marketing.reach.domain.port.ReachRecordSummary summaries;
    private final ReachCaches caches;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public ReportService(TaskRepository tasks, ExecutionRepository executions, MessageRepository messages,
                         com.example.marketing.reach.domain.message.ConversionRepository conversions,
                         ReachRecordSearch search,
                         com.example.marketing.reach.domain.port.ReachRecordSummary summaries, ReachCaches caches,
                         ObjectMapper objectMapper, MeterRegistry meterRegistry, Clock clock) {
        this.summaries = summaries;
        this.conversions = conversions;
        this.tasks = tasks;
        this.executions = executions;
        this.messages = messages;
        this.search = search;
        this.caches = caches;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    public TaskReport report(long taskId) {
        requireTask(taskId);
        String json = caches.report(taskId, () -> write(compute(taskId)));
        try {
            return objectMapper.readValue(json, TaskReport.class);
        } catch (JsonProcessingException e) {
            log.warn("Unreadable cached report of task {}; recomputing", taskId);
            return compute(taskId);
        }
    }

    TaskReport compute(long taskId) {
        int target = executions.findByTaskId(taskId).map(Execution::getTargetCount).orElse(0);
        com.example.marketing.reach.domain.message.ConversionRepository.Totals totals = conversions.totals(taskId);
        return TaskReport.of(taskId, target, messages.countByTask(taskId), totals.conversions(), totals.amount(),
                clock.instant().truncatedTo(ChronoUnit.MILLIS));
    }

    /**
     * Details; {@code query.taskId} is required when Elasticsearch is unavailable.
     */
    public CursorPage<ReachRecord> records(Query query) {
        try {
            return search.search(query);
        } catch (ReachRecordSearch.SearchUnavailableException e) {
            meterRegistry.counter("mkt_es_fallback_total", "index", "mkt_reach_record", "operation", "search")
                    .increment();
            if (query.taskId() == null) {
                throw new BizException(ReachErrorCode.DEPENDENCY_UNAVAILABLE,
                        "Search without a task needs Elasticsearch; retry later");
            }
            log.warn("Record search falls back to MySQL: {}", e.getMessage());
            Long cursor = parseIdCursor(query.cursor());
            CursorPage<com.example.marketing.reach.domain.message.ReachMessage> page = messages.searchByTask(
                    query.taskId(), query.status(), query.skipReason(), query.userId(), cursor,
                    Math.max(1, Math.min(query.size(), ReachRecordSearch.MAX_SIZE)));
            return new CursorPage<>(page.items().stream().map(ReachRecord::of).toList(), page.nextCursor());
        }
    }

    /**
     * Outcome summary (PRD RCH-028): Elasticsearch aggregations; MySQL for one task when ES is unavailable.
     */
    public java.util.List<com.example.marketing.reach.domain.port.ReachRecordSummary.Row> summary(
            com.example.marketing.reach.domain.port.ReachRecordSummary.Query query) {
        try {
            return summaries.summarize(query);
        } catch (ReachRecordSearch.SearchUnavailableException e) {
            meterRegistry.counter("mkt_es_fallback_total", "index", "mkt_reach_record", "operation", "summary")
                    .increment();
            if (query.taskId() == null) {
                throw new BizException(ReachErrorCode.DEPENDENCY_UNAVAILABLE,
                        "A summary without a task needs Elasticsearch; retry later");
            }
            log.warn("Record summary falls back to MySQL: {}", e.getMessage());
            return messages.summary(query.taskId(), query.channel(), query.groupBy());
        }
    }

    private static Long parseIdCursor(String cursor) {
        if (cursor == null || cursor.isBlank() || cursor.contains("_")) {
            return null;
        }
        return Long.parseLong(cursor);
    }

    private void requireTask(long taskId) {
        if (tasks.findById(taskId).isEmpty()) {
            throw new BizException(ReachErrorCode.TASK_NOT_FOUND);
        }
    }

    private String write(TaskReport report) {
        try {
            return objectMapper.writeValueAsString(report);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
