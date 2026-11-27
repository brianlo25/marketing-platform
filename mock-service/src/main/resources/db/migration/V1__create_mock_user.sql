-- Simulated member system (docs/design/02-erd.md section 4). Contact details are fake test data.
CREATE TABLE mock_user (
    id                      BIGINT       NOT NULL COMMENT 'userId (Snowflake), used by every service',
    nickname                VARCHAR(64)  NOT NULL,
    phone                   VARCHAR(20)  NOT NULL,
    email                   VARCHAR(128) NOT NULL,
    push_token              VARCHAR(128) NOT NULL,
    member_level            VARCHAR(16)  NOT NULL COMMENT 'NORMAL, SILVER, GOLD, PLATINUM',
    gender                  VARCHAR(1)   NOT NULL COMMENT 'M, F, U',
    birth_date              DATE         NULL,
    city                    VARCHAR(32)  NULL,
    register_at             DATETIME(3)  NOT NULL,
    marketing_consent_sms   TINYINT      NOT NULL DEFAULT 1,
    marketing_consent_email TINYINT      NOT NULL DEFAULT 1,
    created_at              DATETIME(3)  NOT NULL,
    updated_at              DATETIME(3)  NOT NULL,
    version                 INT          NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_register_at (register_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Simulated members';
