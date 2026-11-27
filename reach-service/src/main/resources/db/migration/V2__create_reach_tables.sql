-- Reach tables for templates, scheduled tasks, executions, shards and messages (docs/design/02-erd.md section 3).
-- Event-trigger columns are used from M5; conversion and subscription tables follow in M5.

CREATE TABLE message_template (
    id         BIGINT       NOT NULL,
    name       VARCHAR(100) NOT NULL,
    channel    VARCHAR(16)  NOT NULL COMMENT 'APP_PUSH, SMS, EMAIL, IN_APP',
    title      VARCHAR(200) NULL COMMENT 'push / in-app title, email subject',
    content    TEXT         NOT NULL COMMENT 'HTML for EMAIL',
    link       VARCHAR(500) NULL COMMENT 'APP_PUSH / IN_APP link, may contain variables',
    variables  JSON         NOT NULL COMMENT 'variable names parsed on save',
    status     VARCHAR(16)  NOT NULL COMMENT 'ACTIVE, DISABLED',
    created_by VARCHAR(64)  NOT NULL,
    deleted    TINYINT      NOT NULL DEFAULT 0,
    created_at DATETIME(3)  NOT NULL,
    updated_at DATETIME(3)  NOT NULL,
    version    INT          NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_channel_status (channel, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Message templates';

CREATE TABLE reach_task (
    id                   BIGINT       NOT NULL,
    name                 VARCHAR(100) NOT NULL,
    task_type            VARCHAR(16)  NOT NULL COMMENT 'SCHEDULED, EVENT',
    channel              VARCHAR(16)  NOT NULL,
    template_id          BIGINT       NOT NULL,
    params               JSON         NOT NULL COMMENT 'task variables, e.g. campaignName, link',
    status               VARCHAR(16)  NOT NULL,
    audience_id          BIGINT       NULL,
    audience_type        VARCHAR(16)  NULL COMMENT 'locked on schedule',
    audience_version     INT          NULL COMMENT 'locked on schedule (DYNAMIC)',
    audience_snapshot_id BIGINT       NULL COMMENT 'locked on schedule (STATIC)',
    send_now             TINYINT      NOT NULL DEFAULT 0,
    schedule_at          DATETIME(3)  NULL COMMENT 'UTC; set to the schedule time for send-now tasks',
    quiet_policy         VARCHAR(16)  NOT NULL DEFAULT 'DEFER' COMMENT 'DEFER, SKIP',
    message_ttl_minutes  INT          NOT NULL DEFAULT 1440,
    conversion_goal      VARCHAR(32)  NOT NULL DEFAULT 'NONE' COMMENT 'NONE, CAMPAIGN_PARTICIPATION, ORDER_PAID',
    goal_campaign_id     BIGINT       NULL,
    trigger_type         VARCHAR(32)  NULL COMMENT 'EVENT: CART_ABANDONED, COUPON_EXPIRING, USER_REGISTERED',
    trigger_config       JSON         NULL COMMENT 'EVENT: {delayMinutes} or {campaignId}',
    cooldown_hours       INT          NULL COMMENT 'EVENT: 1-168, default 24',
    active_from          DATETIME(3)  NULL COMMENT 'EVENT',
    active_to            DATETIME(3)  NULL COMMENT 'EVENT',
    created_by           VARCHAR(64)  NOT NULL,
    deleted              TINYINT      NOT NULL DEFAULT 0,
    finished_at          DATETIME(3)  NULL,
    created_at           DATETIME(3)  NOT NULL,
    updated_at           DATETIME(3)  NOT NULL,
    version              INT          NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_status_schedule (status, schedule_at),
    KEY idx_type_status_trigger (task_type, status, trigger_type),
    KEY idx_template_status (template_id, status),
    KEY idx_goal_campaign (goal_campaign_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Reach tasks';

CREATE TABLE reach_execution (
    id                BIGINT        NOT NULL COMMENT 'executionId',
    task_id           BIGINT        NOT NULL,
    status            VARCHAR(16)   NOT NULL COMMENT 'PREPARING, DISPATCHING, RUNNING, COMPLETED, FAILED, CANCELLED',
    snapshot_id       BIGINT        NULL COMMENT 'snapshot actually used',
    target_count      INT           NOT NULL DEFAULT 0,
    shard_total       INT           NOT NULL DEFAULT 0,
    shard_done        INT           NOT NULL DEFAULT 0,
    dispatch_cursor   BIGINT        NULL COMMENT 'last user id put into a shard',
    dispatch_finished TINYINT       NOT NULL DEFAULT 0,
    error_message     VARCHAR(1024) NULL,
    started_at        DATETIME(3)   NULL,
    finished_at       DATETIME(3)   NULL,
    created_at        DATETIME(3)   NOT NULL,
    updated_at        DATETIME(3)   NOT NULL,
    version           INT           NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_task (task_id),
    KEY idx_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Task executions (one per scheduled task)';

CREATE TABLE reach_shard (
    id           BIGINT      NOT NULL,
    execution_id BIGINT      NOT NULL,
    shard_no     INT         NOT NULL COMMENT 'from 1',
    start_after  BIGINT      NULL COMMENT 'snapshot cursor the shard was read from (exclusive), to rebuild it',
    user_count   INT         NOT NULL,
    status       VARCHAR(16) NOT NULL COMMENT 'PENDING, DONE, SUSPENDED',
    processed_at DATETIME(3) NULL,
    created_at   DATETIME(3) NOT NULL,
    updated_at   DATETIME(3) NOT NULL,
    version      INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_execution_shard (execution_id, shard_no),
    KEY idx_execution_status (execution_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Dispatch shards (user ids live in the MQ message)';

CREATE TABLE reach_message (
    id              BIGINT       NOT NULL COMMENT 'messageId, provider client reference and tracking parameter',
    task_id         BIGINT       NOT NULL,
    execution_id    BIGINT       NULL COMMENT 'NULL for event tasks',
    dedup_key       VARCHAR(128) NOT NULL COMMENT 'B:{executionId}:{userId} for scheduled tasks',
    user_id         BIGINT       NOT NULL,
    channel         VARCHAR(16)  NOT NULL,
    status          VARCHAR(16)  NOT NULL COMMENT 'PENDING, DEFERRED, SENT, DELIVERED, OPENED, CLICKED, FAILED, SKIPPED',
    status_rank     TINYINT      NOT NULL COMMENT 'PENDING/DEFERRED 0, SENT 1, DELIVERED 2, OPENED 3, CLICKED 4, FAILED/SKIPPED 9',
    skip_reason     VARCHAR(32)  NULL,
    fail_reason     VARCHAR(255) NULL,
    title           VARCHAR(200) NULL COMMENT 'rendered',
    content         TEXT         NULL COMMENT 'rendered',
    link            VARCHAR(600) NULL COMMENT 'rendered, with the tracking parameter',
    plan_send_at    DATETIME(3)  NOT NULL COMMENT 'start of the validity period',
    expire_at       DATETIME(3)  NOT NULL,
    deferred_until  DATETIME(3)  NULL,
    freq_counted    TINYINT      NOT NULL DEFAULT 0,
    freq_biz_date   DATE         NULL,
    retry_count     TINYINT      NOT NULL DEFAULT 0,
    next_retry_at   DATETIME(3)  NULL,
    provider_msg_id VARCHAR(64)  NULL,
    sent_at         DATETIME(3)  NULL,
    delivered_at    DATETIME(3)  NULL,
    opened_at       DATETIME(3)  NULL,
    clicked_at      DATETIME(3)  NULL,
    converted       TINYINT      NOT NULL DEFAULT 0,
    read_at         DATETIME(3)  NULL,
    created_at      DATETIME(3)  NOT NULL,
    updated_at      DATETIME(3)  NOT NULL,
    version         INT          NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_dedup_key (dedup_key),
    KEY idx_task_status (task_id, status),
    KEY idx_execution_status (execution_id, status),
    KEY idx_user_clicked (user_id, clicked_at),
    KEY idx_user_channel_created (user_id, channel, created_at),
    KEY idx_status_deferred (status, deferred_until),
    KEY idx_status_next_retry (status, next_retry_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Reach messages, one per user and task run';

CREATE TABLE reach_setting (
    id            BIGINT      NOT NULL,
    setting_key   VARCHAR(64) NOT NULL COMMENT 'frequency_cap, quiet_hours, channel_rate_limit',
    setting_value JSON        NOT NULL,
    updated_by    VARCHAR(64) NOT NULL,
    created_at    DATETIME(3) NOT NULL,
    updated_at    DATETIME(3) NOT NULL,
    version       INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_setting_key (setting_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Global reach settings';

-- PRD 6.12, 6.13 and 6.18 defaults
INSERT INTO reach_setting (id, setting_key, setting_value, updated_by, created_at, updated_at)
VALUES (1, 'frequency_cap', '{"global":3,"APP_PUSH":2,"SMS":1,"EMAIL":1,"IN_APP":5}', 'system',
        UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)),
       (2, 'quiet_hours', '{"start":"22:00","end":"08:00","channels":["APP_PUSH","SMS"],"deferJitterMinutes":30}',
        'system', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)),
       (3, 'channel_rate_limit', '{"APP_PUSH":500,"SMS":50,"EMAIL":100,"IN_APP":1000}', 'system',
        UTC_TIMESTAMP(3), UTC_TIMESTAMP(3));

CREATE TABLE audit_log (
    id            BIGINT      NOT NULL,
    actor_id      VARCHAR(64) NOT NULL,
    actor_role    VARCHAR(16) NOT NULL,
    action        VARCHAR(64) NOT NULL COMMENT 'e.g. REACH_TASK_SCHEDULE',
    resource_type VARCHAR(32) NOT NULL,
    resource_id   VARCHAR(64) NOT NULL,
    detail        JSON        NULL,
    trace_id      VARCHAR(64) NULL,
    created_at    DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_resource (resource_type, resource_id, created_at),
    KEY idx_actor_created (actor_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Admin write audit log';
