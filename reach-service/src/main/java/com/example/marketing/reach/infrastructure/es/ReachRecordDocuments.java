package com.example.marketing.reach.infrastructure.es;

import com.example.marketing.common.es.EsDocument;
import com.example.marketing.common.time.BusinessClock;
import com.example.marketing.reach.domain.message.ReachMessage;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds {@code mkt_reach_record} documents from {@code reach_message} rows (docs/design/06-es-index.md section
 * 2.1). Conversion fields are filled from M5.
 */
public final class ReachRecordDocuments {

    public static final String ALIAS = "mkt_reach_record";

    private ReachRecordDocuments() {
    }

    /**
     * @param readAt when the rows were read; the document version (ADR-0008)
     */
    public static List<EsDocument> build(List<ReachMessage> messages, Instant readAt) {
        return messages.stream().map(m -> document(m, readAt)).toList();
    }

    private static EsDocument document(ReachMessage m, Instant readAt) {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("messageId", m.getId());
        source.put("taskId", m.getTaskId());
        put(source, "executionId", m.getExecutionId());
        source.put("userId", m.getUserId());
        source.put("channel", m.getChannel().name());
        source.put("status", m.getStatus().name());
        source.put("statusRank", m.getStatus().rank());
        put(source, "skipReason", m.getSkipReason() == null ? null : m.getSkipReason().name());
        put(source, "failReason", m.getFailReason());
        put(source, "planSendAt", m.getPlanSendAt());
        put(source, "sentAt", m.getSentAt());
        put(source, "deliveredAt", m.getDeliveredAt());
        put(source, "openedAt", m.getOpenedAt());
        put(source, "clickedAt", m.getClickedAt());
        put(source, "createdAt", m.getCreatedAt());
        if (m.getPlanSendAt() != null) {
            source.put("sendDate", BusinessClock.bizDate(m.getPlanSendAt()).toString());
        }
        source.put("converted", false);
        source.put("conversionAmount", BigDecimal.ZERO);
        source.put("syncedAt", readAt.toString());
        return new EsDocument(m.getId().toString(), readAt.toEpochMilli(), source);
    }

    private static void put(Map<String, Object> source, String field, Object value) {
        if (value instanceof Instant instant) {
            source.put(field, instant.toString());
        } else if (value != null) {
            source.put(field, value);
        }
    }
}
