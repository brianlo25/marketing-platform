package com.example.marketing.common.es;

import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code es_rebuild_job} (docs/design/02-erd.md section 0.2).
 */
@Getter
@Setter
public class EsRebuildJob {

    public static final String RUNNING = "RUNNING";
    public static final String COMPLETED = "COMPLETED";
    public static final String FAILED = "FAILED";

    private Long id;
    private String indexAlias;
    private String targetIndex;
    private String status;
    private long processed;
    private String errorMessage;
    private String createdBy;
    private Instant heartbeatAt;
    private Instant startedAt;
    private Instant finishedAt;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
