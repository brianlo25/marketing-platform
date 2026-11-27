-- Conversion attribution and subscription preferences (docs/design/02-erd.md sections 3.6, 3.8; PRD RCH-019, RCH-020).
CREATE TABLE reach_conversion (
    id              BIGINT        NOT NULL,
    message_id      BIGINT        NOT NULL,
    task_id         BIGINT        NOT NULL,
    user_id         BIGINT        NOT NULL,
    conversion_type VARCHAR(32)   NOT NULL COMMENT 'CAMPAIGN_PARTICIPATION, ORDER_PAID',
    ref_id          BIGINT        NOT NULL COMMENT 'participationId or orderId',
    amount          DECIMAL(18,2) NOT NULL DEFAULT 0,
    converted_at    DATETIME(3)   NOT NULL,
    created_at      DATETIME(3)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_type_ref (conversion_type, ref_id),
    KEY idx_task (task_id),
    KEY idx_message (message_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Conversions attributed to reach messages';

CREATE TABLE user_subscription (
    id         BIGINT      NOT NULL,
    user_id    BIGINT      NOT NULL,
    channel    VARCHAR(16) NOT NULL,
    subscribed TINYINT     NOT NULL COMMENT '0 = unsubscribed',
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    version    INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_channel (user_id, channel)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Marketing subscription per channel; no row = subscribed';
