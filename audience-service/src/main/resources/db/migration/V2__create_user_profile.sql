-- Copy of the member attributes needed for eligibility and audience rules (docs/design/02-erd.md section 2.2).
CREATE TABLE user_profile (
    user_id           BIGINT      NOT NULL COMMENT 'upstream user id',
    member_level      VARCHAR(16) NOT NULL,
    gender            VARCHAR(1)  NOT NULL DEFAULT 'U',
    birth_date        DATE        NULL,
    city              VARCHAR(32) NULL,
    register_at       DATETIME(3) NOT NULL,
    total_order_count INT         NOT NULL DEFAULT 0,
    first_paid_at     DATETIME(3) NULL,
    last_paid_at      DATETIME(3) NULL,
    source_updated_at DATETIME(3) NOT NULL COMMENT 'upstream event time; older events never overwrite newer data',
    created_at        DATETIME(3) NOT NULL,
    updated_at        DATETIME(3) NOT NULL,
    version           INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (user_id),
    KEY idx_register_at (register_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'User attribute copy';
