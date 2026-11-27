-- Campaign management tables (docs/design/02-erd.md sections 1.1-1.3, 1.9, 1.10).
-- Content columns are nullable because drafts may be incomplete; submit validation guarantees them afterwards.

CREATE TABLE campaign (
    id                   BIGINT        NOT NULL,
    name                 VARCHAR(100)  NOT NULL,
    description          VARCHAR(1000) NULL,
    play_type            VARCHAR(32)   NOT NULL COMMENT 'COUPON_CLAIM, LOTTERY',
    status               VARCHAR(32)   NOT NULL COMMENT 'DRAFT, PENDING_REVIEW, PUBLISHED, RUNNING, ENDED, OFFLINE',
    start_at             DATETIME(3)   NULL COMMENT 'UTC; required on submit',
    end_at               DATETIME(3)   NULL COMMENT 'UTC; required on submit',
    budget_amount        DECIMAL(18,2) NULL COMMENT 'NULL = no budget limit',
    min_member_level     VARCHAR(16)   NULL,
    new_customer_only    TINYINT       NOT NULL DEFAULT 0,
    audience_id          BIGINT        NULL,
    audience_type        VARCHAR(16)   NULL COMMENT 'STATIC, DYNAMIC; set on submit',
    audience_version     INT           NULL COMMENT 'locked on submit (DYNAMIC)',
    audience_snapshot_id BIGINT        NULL COMMENT 'locked on submit (STATIC)',
    limit_total          INT           NULL COMMENT 'per-user total participations; required on submit',
    limit_daily          INT           NULL,
    mutex_group          VARCHAR(64)   NULL,
    preheat_status       VARCHAR(16)   NOT NULL DEFAULT 'NONE' COMMENT 'NONE, DONE, FAILED',
    preheated_at         DATETIME(3)   NULL,
    created_by           VARCHAR(64)   NOT NULL,
    submitted_by         VARCHAR(64)   NULL,
    submitted_at         DATETIME(3)   NULL,
    reviewed_by          VARCHAR(64)   NULL,
    reviewed_at          DATETIME(3)   NULL,
    reject_reason        VARCHAR(500)  NULL,
    offline_reason       VARCHAR(500)  NULL,
    offline_at           DATETIME(3)   NULL,
    deleted              TINYINT       NOT NULL DEFAULT 0,
    created_at           DATETIME(3)   NOT NULL,
    updated_at           DATETIME(3)   NOT NULL,
    version              INT           NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_status_start (status, start_at),
    KEY idx_status_end (status, end_at),
    KEY idx_created_at (created_at),
    KEY idx_mutex_group (mutex_group)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Campaign';

CREATE TABLE campaign_prize (
    id               BIGINT        NOT NULL,
    campaign_id      BIGINT        NOT NULL,
    name             VARCHAR(100)  NOT NULL,
    sort_no          INT           NOT NULL,
    probability_bp   INT           NULL COMMENT 'basis points, LOTTERY only',
    stock_total      INT           NULL COMMENT 'required on submit; only increases afterwards',
    issued_count     INT           NOT NULL DEFAULT 0 COMMENT 'written back by reconciliation, not real-time',
    coupon_type      VARCHAR(32)   NULL COMMENT 'FIXED_AMOUNT, PERCENTAGE, FREE_SHIPPING',
    face_value       DECIMAL(18,2) NULL,
    discount_percent DECIMAL(5,2)  NULL COMMENT '15.00 = 15% off',
    min_spend        DECIMAL(18,2) NOT NULL DEFAULT 0,
    max_discount     DECIMAL(18,2) NULL,
    unit_cost        DECIMAL(18,2) NULL COMMENT 'budget cost per coupon, fixed on submit',
    valid_type       VARCHAR(16)   NULL COMMENT 'FIXED, RELATIVE',
    valid_from       DATETIME(3)   NULL,
    valid_to         DATETIME(3)   NULL,
    valid_days       INT           NULL,
    created_at       DATETIME(3)   NOT NULL,
    updated_at       DATETIME(3)   NOT NULL,
    version          INT           NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_campaign (campaign_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Campaign prize with coupon spec';

CREATE TABLE campaign_status_log (
    id            BIGINT       NOT NULL,
    campaign_id   BIGINT       NOT NULL,
    from_status   VARCHAR(32)  NOT NULL,
    to_status     VARCHAR(32)  NOT NULL,
    action        VARCHAR(32)  NOT NULL COMMENT 'SUBMIT, APPROVE, REJECT, WITHDRAW, START, END, OFFLINE',
    operator_type VARCHAR(16)  NOT NULL COMMENT 'ADMIN, SYSTEM',
    operator_id   VARCHAR(64)  NULL,
    reason        VARCHAR(500) NULL,
    created_at    DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_campaign_created (campaign_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Campaign status history';

CREATE TABLE audit_log (
    id            BIGINT      NOT NULL,
    actor_id      VARCHAR(64) NOT NULL,
    actor_role    VARCHAR(16) NOT NULL,
    action        VARCHAR(64) NOT NULL COMMENT 'e.g. CAMPAIGN_APPROVE',
    resource_type VARCHAR(32) NOT NULL,
    resource_id   VARCHAR(64) NOT NULL,
    detail        JSON        NULL,
    trace_id      VARCHAR(64) NULL,
    created_at    DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_resource (resource_type, resource_id, created_at),
    KEY idx_actor_created (actor_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Admin write audit log';

CREATE TABLE campaign_setting (
    id            BIGINT      NOT NULL,
    setting_key   VARCHAR(64) NOT NULL,
    setting_value JSON        NOT NULL,
    updated_by    VARCHAR(64) NOT NULL,
    created_at    DATETIME(3) NOT NULL,
    updated_at    DATETIME(3) NOT NULL,
    version       INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_setting_key (setting_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'System parameters; code defaults apply when a key is absent';
