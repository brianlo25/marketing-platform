-- Simulated paid orders (docs/design/02-erd.md section 4, PRD PLT-011).
CREATE TABLE mock_order (
    id         BIGINT        NOT NULL,
    user_id    BIGINT        NOT NULL,
    amount     DECIMAL(18,2) NOT NULL,
    coupon_ids JSON          NOT NULL,
    paid_at    DATETIME(3)   NOT NULL,
    created_at DATETIME(3)   NOT NULL,
    PRIMARY KEY (id),
    KEY idx_user_paid (user_id, paid_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Simulated paid orders';
