-- Infrastructure tables shared by every service schema (docs/design/02-erd.md section 0.1).

CREATE TABLE outbox_message (
    id            BIGINT       NOT NULL COMMENT 'Snowflake id, also used as eventId',
    topic         VARCHAR(64)  NOT NULL,
    tag           VARCHAR(64)  NOT NULL DEFAULT '',
    msg_key       VARCHAR(128) NOT NULL COMMENT 'RocketMQ keys / business idempotency key',
    payload       MEDIUMTEXT   NOT NULL COMMENT 'JSON envelope',
    status        VARCHAR(16)  NOT NULL COMMENT 'NEW, SENT, FAILED',
    retry_count   INT          NOT NULL DEFAULT 0,
    next_retry_at DATETIME(3)  NOT NULL COMMENT 'UTC; also used as the relay claim lease',
    sent_at       DATETIME(3)  NULL,
    created_at    DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_status_next_retry (status, next_retry_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Transactional outbox (ADR-0001)';

CREATE TABLE mq_consume_record (
    id             BIGINT       NOT NULL,
    consumer_group VARCHAR(64)  NOT NULL,
    msg_key        VARCHAR(128) NOT NULL COMMENT 'business eventId',
    created_at     DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_group_key (consumer_group, msg_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Consumer idempotency when no business unique key exists';

CREATE TABLE mq_dead_letter (
    id              BIGINT        NOT NULL,
    consumer_group  VARCHAR(64)   NOT NULL,
    topic           VARCHAR(64)   NOT NULL,
    tag             VARCHAR(64)   NOT NULL DEFAULT '',
    msg_id          VARCHAR(64)   NOT NULL,
    msg_key         VARCHAR(128)  NOT NULL DEFAULT '',
    payload         MEDIUMTEXT    NOT NULL,
    error_message   VARCHAR(1024) NOT NULL DEFAULT '',
    reconsume_times INT           NOT NULL DEFAULT 0,
    status          VARCHAR(16)   NOT NULL COMMENT 'NEW, RESENT, IGNORED',
    resent_at       DATETIME(3)   NULL,
    resent_by       VARCHAR(64)   NULL,
    created_at      DATETIME(3)   NOT NULL,
    updated_at      DATETIME(3)   NOT NULL,
    version         INT           NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_group_status_created (consumer_group, status, created_at),
    KEY idx_msg_key (msg_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Application-level DLQ (ADR-0005)';
