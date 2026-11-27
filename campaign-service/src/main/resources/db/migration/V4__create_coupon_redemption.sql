-- Coupon redemption by paid orders (docs/design/02-erd.md section 1.6, PRD CMP-309).
CREATE TABLE coupon_redemption (
    id           BIGINT        NOT NULL,
    order_id     BIGINT        NOT NULL COMMENT 'mock order',
    user_id      BIGINT        NOT NULL,
    order_amount DECIMAL(18,2) NOT NULL,
    coupon_ids   JSON          NOT NULL,
    result       VARCHAR(16)   NOT NULL COMMENT 'SUCCESS, FAILED',
    fail_reason  VARCHAR(64)   NULL,
    created_at   DATETIME(3)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_order (order_id),
    KEY idx_user_created (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Coupon redemption per order';
