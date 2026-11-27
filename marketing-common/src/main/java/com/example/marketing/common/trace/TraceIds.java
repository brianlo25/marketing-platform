package com.example.marketing.common.trace;

import org.slf4j.MDC;

/**
 * Reads the current trace id. Micrometer Tracing puts {@code traceId} into the SLF4J MDC for the active span.
 */
public final class TraceIds {

    public static final String MDC_TRACE_ID = "traceId";

    private TraceIds() {
    }

    /**
     * @return the current trace id, or {@code null} when no trace is active
     */
    public static String current() {
        String traceId = MDC.get(MDC_TRACE_ID);
        return traceId == null || traceId.isBlank() ? null : traceId;
    }
}
