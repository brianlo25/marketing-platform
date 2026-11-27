-- Tags, behaviour aggregation, audiences, versions, snapshots, references and full sync
-- (docs/design/02-erd.md section 2; PRD AUD-001~AUD-011).

CREATE TABLE tag_definition (
    id          BIGINT       NOT NULL,
    code        VARCHAR(64)  NOT NULL COMMENT '^[a-z][a-z0-9_]{1,63}$',
    name        VARCHAR(100) NOT NULL,
    description VARCHAR(500) NULL,
    category    VARCHAR(16)  NOT NULL COMMENT 'ATTRIBUTE, BEHAVIOR',
    data_type   VARCHAR(16)  NOT NULL COMMENT 'STRING, NUMBER, BOOLEAN, DATE, ENUM',
    enum_values JSON         NULL COMMENT 'ENUM options, in order when ordered = 1',
    ordered     TINYINT      NOT NULL DEFAULT 0,
    source      VARCHAR(16)  NOT NULL COMMENT 'PROFILE, DERIVED, CUSTOM, EVENT',
    builtin     TINYINT      NOT NULL DEFAULT 0,
    status      VARCHAR(16)  NOT NULL COMMENT 'ACTIVE, DISABLED',
    created_at  DATETIME(3)  NOT NULL,
    updated_at  DATETIME(3)  NOT NULL,
    version     INT          NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Tag definitions';

-- Built-in tags (PRD 6.9.3) and behaviour event types; fixed ids below the Snowflake range
INSERT INTO tag_definition (id, code, name, description, category, data_type, enum_values, ordered, source, builtin,
                            status, created_at, updated_at, version)
VALUES (1, 'member_level', '會員等級', NULL, 'ATTRIBUTE', 'ENUM', JSON_ARRAY('NORMAL', 'SILVER', 'GOLD', 'PLATINUM'),
        1, 'PROFILE', 1, 'ACTIVE', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), 0),
       (2, 'gender', '性別', 'M／F／U', 'ATTRIBUTE', 'ENUM', JSON_ARRAY('M', 'F', 'U'), 0, 'PROFILE', 1, 'ACTIVE',
        UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), 0),
       (3, 'age', '年齡', '由生日計算（Asia/Taipei 今天）', 'ATTRIBUTE', 'NUMBER', NULL, 0, 'DERIVED', 1, 'ACTIVE',
        UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), 0),
       (4, 'city', '居住城市', NULL, 'ATTRIBUTE', 'STRING', NULL, 0, 'PROFILE', 1, 'ACTIVE', UTC_TIMESTAMP(3),
        UTC_TIMESTAMP(3), 0),
       (5, 'register_date', '註冊日期', 'Asia/Taipei 日期', 'ATTRIBUTE', 'DATE', NULL, 0, 'DERIVED', 1, 'ACTIVE',
        UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), 0),
       (6, 'is_new_customer', '新客', '註冊 30 天內且沒有已付款訂單（PRD 6.3）', 'ATTRIBUTE', 'BOOLEAN', NULL, 0,
        'DERIVED', 1, 'ACTIVE', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), 0),
       (7, 'total_order_count', '累計已付款訂單數', NULL, 'ATTRIBUTE', 'NUMBER', NULL, 0, 'PROFILE', 1, 'ACTIVE',
        UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), 0),
       (101, 'page_view', '瀏覽頁面', 'PAGE_VIEW', 'BEHAVIOR', 'NUMBER', NULL, 0, 'EVENT', 1, 'ACTIVE',
        UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), 0),
       (102, 'cart_add', '加入購物車', 'CART_ADD', 'BEHAVIOR', 'NUMBER', NULL, 0, 'EVENT', 1, 'ACTIVE',
        UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), 0),
       (103, 'order_paid', '付款訂單', 'ORDER_PAID；可用 SUM 加總金額', 'BEHAVIOR', 'NUMBER', NULL, 0, 'EVENT', 1,
        'ACTIVE', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), 0),
       (104, 'login', '登入', 'LOGIN', 'BEHAVIOR', 'NUMBER', NULL, 0, 'EVENT', 1, 'ACTIVE', UTC_TIMESTAMP(3),
        UTC_TIMESTAMP(3), 0),
       (105, 'campaign_participated', '參與活動', 'CAMPAIGN_PARTICIPATED', 'BEHAVIOR', 'NUMBER', NULL, 0, 'EVENT', 1,
        'ACTIVE', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), 0);

CREATE TABLE user_tag_value (
    id           BIGINT        NOT NULL,
    user_id      BIGINT        NOT NULL,
    tag_code     VARCHAR(64)   NOT NULL,
    value_string VARCHAR(255)  NULL COMMENT 'STRING / ENUM',
    value_number DECIMAL(18,4) NULL,
    value_bool   TINYINT       NULL,
    value_date   DATE          NULL,
    created_at   DATETIME(3)   NOT NULL,
    updated_at   DATETIME(3)   NOT NULL,
    version      INT           NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_tag (user_id, tag_code),
    KEY idx_tag (tag_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Custom tag values';

CREATE TABLE user_behavior_daily (
    id          BIGINT        NOT NULL,
    user_id     BIGINT        NOT NULL,
    event_type  VARCHAR(32)   NOT NULL,
    biz_date    DATE          NOT NULL COMMENT 'Asia/Taipei business day',
    event_count INT           NOT NULL DEFAULT 0,
    amount_sum  DECIMAL(18,2) NOT NULL DEFAULT 0,
    created_at  DATETIME(3)   NOT NULL,
    updated_at  DATETIME(3)   NOT NULL,
    version     INT           NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_event_date (user_id, event_type, biz_date),
    KEY idx_biz_date (biz_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Daily behaviour aggregation';

CREATE TABLE audience (
    id                 BIGINT       NOT NULL,
    name               VARCHAR(100) NOT NULL,
    description        VARCHAR(500) NULL,
    type               VARCHAR(16)  NOT NULL COMMENT 'STATIC, DYNAMIC',
    origin             VARCHAR(16)  NOT NULL COMMENT 'RULE, IMPORT',
    status             VARCHAR(16)  NOT NULL COMMENT 'ACTIVE, DISABLED',
    current_version    INT          NULL COMMENT 'NULL for IMPORT',
    latest_snapshot_id BIGINT       NULL COMMENT 'latest COMPLETED snapshot',
    created_by         VARCHAR(64)  NOT NULL,
    deleted            TINYINT      NOT NULL DEFAULT 0,
    created_at         DATETIME(3)  NOT NULL,
    updated_at         DATETIME(3)  NOT NULL,
    version            INT          NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_status_created (status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Audiences';

CREATE TABLE audience_version (
    id          BIGINT      NOT NULL,
    audience_id BIGINT      NOT NULL,
    version_no  INT         NOT NULL,
    rule_tree   JSON        NOT NULL,
    leaf_count  INT         NOT NULL,
    depth       INT         NOT NULL,
    created_by  VARCHAR(64) NOT NULL,
    created_at  DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_audience_version (audience_id, version_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Immutable rule versions (insert only)';

CREATE TABLE audience_snapshot (
    id            BIGINT        NOT NULL,
    audience_id   BIGINT        NOT NULL,
    version_no    INT           NULL COMMENT 'NULL for IMPORT',
    purpose       VARCHAR(16)   NOT NULL COMMENT 'MANUAL, TASK, IMPORT',
    status        VARCHAR(16)   NOT NULL COMMENT 'PENDING, RUNNING, COMPLETED, FAILED',
    total_count   INT           NOT NULL DEFAULT 0,
    scanned_users INT           NOT NULL DEFAULT 0,
    heartbeat_at  DATETIME(3)   NULL,
    error_message VARCHAR(1024) NULL,
    started_at    DATETIME(3)   NULL,
    finished_at   DATETIME(3)   NULL,
    expire_at     DATETIME(3)   NULL COMMENT 'finished_at + 30 days; referenced snapshots are kept',
    created_by    VARCHAR(64)   NOT NULL,
    created_at    DATETIME(3)   NOT NULL,
    updated_at    DATETIME(3)   NOT NULL,
    version       INT           NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_audience_created (audience_id, created_at),
    KEY idx_status_heartbeat (status, heartbeat_at),
    KEY idx_expire_at (expire_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Audience snapshots';

CREATE TABLE audience_snapshot_member (
    id          BIGINT NOT NULL,
    snapshot_id BIGINT NOT NULL,
    user_id     BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_snapshot_user (snapshot_id, user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Snapshot members';

CREATE TABLE audience_reference (
    id          BIGINT      NOT NULL,
    audience_id BIGINT      NOT NULL,
    ref_type    VARCHAR(32) NOT NULL COMMENT 'CAMPAIGN, REACH_TASK',
    ref_id      BIGINT      NOT NULL,
    version_no  INT         NULL,
    snapshot_id BIGINT      NULL,
    active      TINYINT     NOT NULL DEFAULT 1,
    created_at  DATETIME(3) NOT NULL,
    updated_at  DATETIME(3) NOT NULL,
    version     INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ref (ref_type, ref_id),
    KEY idx_audience_active (audience_id, active),
    KEY idx_snapshot_active (snapshot_id, active)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Who uses which audience version / snapshot';

CREATE TABLE user_sync_job (
    id            BIGINT        NOT NULL,
    status        VARCHAR(16)   NOT NULL COMMENT 'PENDING, RUNNING, COMPLETED, FAILED',
    cursor_id     BIGINT        NOT NULL DEFAULT 0 COMMENT 'last synced user_id',
    synced_count  INT           NOT NULL DEFAULT 0,
    heartbeat_at  DATETIME(3)   NULL,
    error_message VARCHAR(1024) NULL,
    started_at    DATETIME(3)   NULL,
    finished_at   DATETIME(3)   NULL,
    created_by    VARCHAR(64)   NOT NULL,
    created_at    DATETIME(3)   NOT NULL,
    updated_at    DATETIME(3)   NOT NULL,
    version       INT           NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Full user sync jobs';

CREATE TABLE audit_log (
    id            BIGINT      NOT NULL,
    actor_id      VARCHAR(64) NOT NULL,
    actor_role    VARCHAR(16) NOT NULL,
    action        VARCHAR(64) NOT NULL COMMENT 'e.g. AUDIENCE_CREATE',
    resource_type VARCHAR(32) NOT NULL,
    resource_id   VARCHAR(64) NOT NULL,
    detail        JSON        NULL,
    trace_id      VARCHAR(64) NULL,
    created_at    DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_resource (resource_type, resource_id, created_at),
    KEY idx_actor_created (actor_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Admin write audit log';
