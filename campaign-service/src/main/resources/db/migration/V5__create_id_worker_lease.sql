-- Snowflake worker ID leases (ADR-0012, docs/design/02-erd.md section 0.1). One row per worker ID in use; expiry
-- uses the database clock. The primary key is the worker ID itself (0-1023), not a Snowflake ID: the row is what
-- hands out the worker ID a Snowflake generator needs.

CREATE TABLE id_worker_lease (
    worker_id  INT          NOT NULL COMMENT 'Snowflake worker ID, 0-1023',
    owner      VARCHAR(128) NOT NULL COMMENT 'instance holding the lease: host name and a random suffix',
    expires_at DATETIME(3)  NOT NULL COMMENT 'UTC, from the database clock; renewed every 20 s, TTL 60 s',
    created_at DATETIME(3)  NOT NULL,
    updated_at DATETIME(3)  NOT NULL,
    version    INT          NOT NULL DEFAULT 0,
    PRIMARY KEY (worker_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Snowflake worker ID leases (ADR-0012)';
