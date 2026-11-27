-- Simulated channel providers (docs/design/02-erd.md section 4, PRD RCH-007).
CREATE TABLE mock_channel_config (
    channel               VARCHAR(16)   NOT NULL COMMENT 'APP_PUSH, SMS, EMAIL',
    latency_ms            INT           NOT NULL DEFAULT 20,
    failure_rate          DECIMAL(5, 4) NOT NULL DEFAULT 0 COMMENT 'share of sends answered 503',
    delivery_failure_rate DECIMAL(5, 4) NOT NULL DEFAULT 0 COMMENT 'share of accepted sends that fail to deliver',
    qps_limit             INT           NOT NULL COMMENT 'sends per second, above which 429',
    receipt_max_delay_ms  INT           NOT NULL DEFAULT 5000 COMMENT 'receipt within 0..this after acceptance',
    updated_at            DATETIME(3)   NOT NULL,
    PRIMARY KEY (channel)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Simulated provider settings';

-- PRD 6.18 provider limits; IN_APP is a platform channel and never reaches mock-service (design README C4)
INSERT INTO mock_channel_config (channel, latency_ms, failure_rate, delivery_failure_rate, qps_limit,
                                 receipt_max_delay_ms, updated_at)
VALUES ('APP_PUSH', 20, 0, 0.02, 500, 5000, UTC_TIMESTAMP(3)),
       ('SMS', 50, 0, 0.02, 50, 5000, UTC_TIMESTAMP(3)),
       ('EMAIL', 50, 0, 0.02, 100, 5000, UTC_TIMESTAMP(3));

CREATE TABLE mock_channel_record (
    id              BIGINT       NOT NULL,
    channel         VARCHAR(16)  NOT NULL,
    message_id      BIGINT       NOT NULL COMMENT 'reach messageId (client reference)',
    provider_msg_id VARCHAR(64)  NOT NULL,
    recipient       VARCHAR(128) NOT NULL COMMENT 'masked',
    title           VARCHAR(200) NULL,
    content         TEXT         NOT NULL,
    link            VARCHAR(600) NULL,
    result          VARCHAR(16)  NOT NULL COMMENT 'ACCEPTED',
    delivery_result VARCHAR(16)  NULL COMMENT 'DELIVERED, DELIVERY_FAILED',
    created_at      DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_channel_message (channel, message_id),
    KEY idx_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Messages accepted by the simulated providers';
