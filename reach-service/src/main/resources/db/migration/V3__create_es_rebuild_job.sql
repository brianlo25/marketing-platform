-- Elasticsearch rebuild jobs (docs/design/02-erd.md section 0.2, ADR-0008).
CREATE TABLE es_rebuild_job (
    id            BIGINT        NOT NULL,
    index_alias   VARCHAR(64)   NOT NULL COMMENT 'e.g. mkt_user_profile',
    target_index  VARCHAR(128)  NULL COMMENT 'physical index being built',
    status        VARCHAR(16)   NOT NULL COMMENT 'RUNNING, COMPLETED, FAILED',
    processed     INT           NOT NULL DEFAULT 0,
    error_message VARCHAR(1024) NULL,
    created_by    VARCHAR(64)   NOT NULL,
    heartbeat_at  DATETIME(3)   NOT NULL,
    started_at    DATETIME(3)   NOT NULL,
    finished_at   DATETIME(3)   NULL,
    created_at    DATETIME(3)   NOT NULL,
    updated_at    DATETIME(3)   NOT NULL,
    version       INT           NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_alias_created (index_alias, created_at),
    KEY idx_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Elasticsearch rebuild jobs';
