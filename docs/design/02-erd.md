# 02 資料模型（ERD）

| 項目 | 內容 |
|---|---|
| 對應 PRD | v1.1 |
| 狀態 | 已確認（2026-11-27） |

## 0. 共通約定

- 每個服務一個 schema：`mkt_campaign`、`mkt_audience`、`mkt_reach`、`mkt_mock`；字元集 `utf8mb4`、排序 `utf8mb4_0900_ai_ci`；引擎 InnoDB。
- 主鍵 `id BIGINT`（Snowflake，應用端產生），**不使用自增**、**不使用外鍵**。例外：`user_profile.user_id`、`mock_user.id` 直接使用上游的用戶 ID（同樣是 Snowflake BIGINT）。
- 共通欄位（下表中以「共通欄位」表示）：

  | 欄位 | 型別 | 說明 |
  |---|---|---|
  | `created_at` | `DATETIME(3) NOT NULL` | UTC |
  | `updated_at` | `DATETIME(3) NOT NULL` | UTC，應用端寫入 |
  | `version` | `INT NOT NULL DEFAULT 0` | 樂觀鎖 |

  需要軟刪除的表另加 `deleted TINYINT NOT NULL DEFAULT 0`；只寫不改的記錄表（log、流水）只有 `created_at`。
- 時間一律 UTC，`DATETIME(3)`；金額 `DECIMAL(18,2)`；列舉以 `VARCHAR(32)` 儲存名稱（可讀性優先）。
- JSON 欄位使用 MySQL `JSON` 型別，只存「整體讀寫、不需要被條件查詢」的結構。
- Flyway：每個服務 `V1__create_infrastructure_tables.sql`（0.1 的基礎表）起算，業務表依里程碑新增（campaign：`V2__create_campaign_tables.sql`）；已合入的 migration 不修改。

### 0.1 每個 schema 都有的基礎表

| 表 | 用途 | 使用者 |
|---|---|---|
| `outbox_message` | DB 變更與事件送出的一致性（[ADR-0001](../adr/0001-outbox-for-db-change-events.md)） | campaign、audience（保留）、reach、mock 不需要 |
| `mq_consume_record` | 沒有業務唯一鍵可用時的消費冪等記錄 | 全部 |
| `mq_dead_letter` | 應用層 DLQ（[ADR-0005](../adr/0005-application-level-dlq.md)） | 全部 |
| `id_worker_lease` | Snowflake worker ID 租約（[ADR-0012](../adr/0012-snowflake-worker-id-via-database-lease.md)） | campaign、audience、reach（mock 用固定 worker ID） |

**`outbox_message`**

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `topic` | VARCHAR(64) | |
| `tag` | VARCHAR(64) | |
| `msg_key` | VARCHAR(128) | RocketMQ keys，用於查詢與消費冪等 |
| `payload` | MEDIUMTEXT | `{"headers": {"traceparent": …}, "body": <MqEnvelope>}`：送出時 body 為訊息內容、headers 為 user property |
| `status` | VARCHAR(16) | `NEW` → `SENT`；送出失敗累計 `retry_count`，超過 10 次 → `FAILED`（告警，可由 DLQ API 重送） |
| `retry_count` | INT | |
| `next_retry_at` | DATETIME(3) | 退避：1s、2s、4s… 上限 60s |
| `sent_at` | DATETIME(3) NULL | |
| `created_at` | DATETIME(3) | |

索引：`idx_status_next_retry (status, next_retry_at)`。已送出的記錄保留 3 天後由排程刪除。

**`mq_consume_record`**

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `consumer_group` | VARCHAR(64) | |
| `msg_key` | VARCHAR(128) | 業務事件 ID（`eventId`） |
| `created_at` | DATETIME(3) | |

索引：`uk_group_key (consumer_group, msg_key)`。與業務寫入在同一個交易中插入；保留 7 天。

**`mq_dead_letter`**

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `consumer_group` | VARCHAR(64) | |
| `topic` / `tag` | VARCHAR(64) | 原始 topic、tag |
| `msg_id` | VARCHAR(64) | RocketMQ msgId |
| `msg_key` | VARCHAR(128) | |
| `payload` | MEDIUMTEXT | 原始訊息內容 |
| `error_message` | VARCHAR(1024) | 最後一次失敗原因（例外類別＋訊息） |
| `reconsume_times` | INT | |
| `status` | VARCHAR(16) | `NEW` → `RESENT`／`IGNORED` |
| `resent_at` / `resent_by` | DATETIME(3) / VARCHAR(64) | |
| 共通欄位 | | |

索引：`idx_group_status_created (consumer_group, status, created_at)`、`idx_msg_key (msg_key)`。

**`id_worker_lease`**（2026-11-30 新增，`V5__create_id_worker_lease.sql`）

| 欄位 | 型別 | 說明 |
|---|---|---|
| `worker_id` | INT PK | Snowflake worker ID，0–1023。**主鍵例外**：這張表分配 Snowflake 需要的 worker ID，無法用 Snowflake 產生自己的主鍵 |
| `owner` | VARCHAR(128) | 持有租約的實例（主機名稱＋隨機字尾） |
| `expires_at` | DATETIME(3) | UTC，由資料庫時鐘計算；每 20 秒續約，TTL 60 秒 |
| 共通欄位 | | `created_at`、`updated_at`、`version` |

沒有其他索引：所有語句都以主鍵定位單一列。

---

### 0.2 使用 Elasticsearch 的服務另有的表（audience、reach）

**`es_rebuild_job`**：ES 全量重建任務（ADR-0008，[06-es-index §0.5](06-es-index.md#05-重建aud-016rch-029)）。

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `index_alias` | VARCHAR(64) | 例：`mkt_user_profile` |
| `target_index` | VARCHAR(128) NULL | 新建立的實體 index |
| `status` | VARCHAR(16) | `RUNNING`、`COMPLETED`、`FAILED` |
| `processed` | INT | 已寫入的文件數 |
| `error_message` | VARCHAR(1024) NULL | |
| `created_by` | VARCHAR(64) | 觸發的管理者 |
| `heartbeat_at` | DATETIME(3) | |
| `started_at` / `finished_at` | DATETIME(3) | |
| `created_at` / `updated_at` / `version` | | 共通欄位 |

索引：`idx_alias_created (index_alias, created_at)`、`idx_status (status)`。

## 1. mkt_campaign

```mermaid
erDiagram
    campaign ||--|{ campaign_prize : has
    campaign ||--o{ campaign_status_log : logs
    campaign ||--o{ participation : receives
    participation ||--o| user_coupon : grants
    campaign_prize ||--o{ user_coupon : spec
    campaign ||--o{ reconcile_report : reconciles
    user_coupon }o--o| coupon_redemption : "used in"
    blacklist
    audit_log
    campaign_setting
```

### 1.1 `campaign` 活動

> 草稿可以不完整（PRD US-01）：`start_at`、`end_at`、`limit_total` 允許 NULL，提交驗證保證 PENDING_REVIEW 之後一定有值。`preheat_status`／`preheated_at` 是技術欄位，更新時不遞增 `version`，避免與營運的樂觀鎖衝突。

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `name` | VARCHAR(100) | |
| `description` | VARCHAR(1000) NULL | |
| `play_type` | VARCHAR(32) | `COUPON_CLAIM`、`LOTTERY` |
| `status` | VARCHAR(32) | `DRAFT`、`PENDING_REVIEW`、`PUBLISHED`、`RUNNING`、`ENDED`、`OFFLINE` |
| `start_at` / `end_at` | DATETIME(3) | |
| `budget_amount` | DECIMAL(18,2) NULL | NULL＝不限預算 |
| `min_member_level` | VARCHAR(16) NULL | `NORMAL`／`SILVER`／`GOLD`／`PLATINUM` |
| `new_customer_only` | TINYINT | |
| `audience_id` | BIGINT NULL | 指定人群門檻 |
| `audience_type` | VARCHAR(16) NULL | `STATIC`／`DYNAMIC`（提交時由 audience 回傳） |
| `audience_version` | INT NULL | 提交時鎖定（DYNAMIC） |
| `audience_snapshot_id` | BIGINT NULL | 提交時鎖定（STATIC） |
| `limit_total` | INT | 每人總參與次數上限，≥ 1 |
| `limit_daily` | INT NULL | 每人每日上限 |
| `mutex_group` | VARCHAR(64) NULL | 互斥群組代碼（P1） |
| `preheat_status` | VARCHAR(16) | `NONE`、`DONE`、`FAILED` |
| `preheated_at` | DATETIME(3) NULL | |
| `created_by` | VARCHAR(64) | 管理端帳號 |
| `submitted_by` / `submitted_at` | VARCHAR(64) / DATETIME(3) NULL | |
| `reviewed_by` / `reviewed_at` | VARCHAR(64) / DATETIME(3) NULL | 核准或駁回者 |
| `reject_reason` | VARCHAR(500) NULL | 最近一次駁回原因 |
| `offline_reason` | VARCHAR(500) NULL | |
| `offline_at` | DATETIME(3) NULL | |
| `deleted` | TINYINT | 只有 DRAFT 可刪 |
| 共通欄位 | | |

索引：

- `idx_status_start (status, start_at)`：排程找 PUBLISHED 待開始
- `idx_status_end (status, end_at)`：排程找 RUNNING 待結束
- `idx_created_at (created_at)`：管理端列表預設排序
- `idx_mutex_group (mutex_group)`

### 1.2 `campaign_prize` 獎品（含券規格）

> 草稿可以不完整：`stock_total`、`coupon_type`、`valid_type` 允許 NULL，由提交驗證檢查。編輯草稿時整批刪除後重建獎品（ID 會改變）。

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `campaign_id` | BIGINT | |
| `name` | VARCHAR(100) | |
| `sort_no` | INT | |
| `probability_bp` | INT NULL | 萬分比（只用於 LOTTERY）；COUPON_CLAIM 為 NULL |
| `stock_total` | INT | ≥ 1；追加庫存時增加 |
| `issued_count` | INT | 對帳回寫的 DB 已發數（非即時） |
| `coupon_type` | VARCHAR(32) | `FIXED_AMOUNT`、`PERCENTAGE`、`FREE_SHIPPING` |
| `face_value` | DECIMAL(18,2) NULL | FIXED_AMOUNT 面額 |
| `discount_percent` | DECIMAL(5,2) NULL | PERCENTAGE 折扣百分比，例：`15.00` 代表折 15%（85 折） |
| `min_spend` | DECIMAL(18,2) | 最低消費，預設 0 |
| `max_discount` | DECIMAL(18,2) NULL | PERCENTAGE 必填的折抵上限 |
| `unit_cost` | DECIMAL(18,2) | 預算成本（PRD 6.4.4），提交時計算並固定 |
| `valid_type` | VARCHAR(16) | `FIXED`、`RELATIVE` |
| `valid_from` / `valid_to` | DATETIME(3) NULL | FIXED |
| `valid_days` | INT NULL | RELATIVE：發放後 N 天，到第 N 天 23:59:59（Asia/Taipei） |
| 共通欄位 | | |

索引：`idx_campaign (campaign_id)`。

### 1.3 `campaign_status_log` 狀態歷程

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `campaign_id` | BIGINT | |
| `from_status` / `to_status` | VARCHAR(32) | |
| `action` | VARCHAR(32) | `SUBMIT`、`APPROVE`、`REJECT`、`WITHDRAW`、`START`、`END`、`OFFLINE` |
| `operator_type` | VARCHAR(16) | `ADMIN`、`SYSTEM` |
| `operator_id` | VARCHAR(64) NULL | |
| `reason` | VARCHAR(500) NULL | |
| `created_at` | DATETIME(3) | |

索引：`idx_campaign_created (campaign_id, created_at)`。

### 1.4 `participation` 參與記錄

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | participationId，在參與請求中產生，貫穿 Redis 流水、MQ、券 |
| `campaign_id` | BIGINT | |
| `user_id` | BIGINT | |
| `seq` | INT | 該用戶在此活動的第幾次參與（Lua 回傳） |
| `biz_date` | DATE | 業務日（Asia/Taipei） |
| `idempotency_key` | VARCHAR(64) | |
| `result` | VARCHAR(16) | `WIN`、`MISS` |
| `prize_id` | BIGINT NULL | MISS 時為 NULL |
| `cost` | DECIMAL(18,2) | 占用預算，MISS 為 0 |
| `grant_status` | VARCHAR(16) | `NONE`（MISS）、`PENDING`、`GRANTED` |
| `source` | VARCHAR(16) | `NORMAL`、`RECONCILE`（對帳補寫） |
| `client_ip` | VARCHAR(45) NULL | |
| `device_id` | VARCHAR(64) NULL | |
| `participated_at` | DATETIME(3) | Lua 執行時間 |
| 共通欄位 | | |

索引：

- `uk_campaign_user_seq (campaign_id, user_id, seq)`：DB 兜底，防止同一次扣減重複落庫
- `uk_user_idem (user_id, idempotency_key)`：防止 Redis 冪等 key 遺失時重複參與
- `idx_campaign_time (campaign_id, participated_at)`：管理端查詢、對帳彙總
- `idx_user_time (user_id, participated_at)`：用戶查詢自己的記錄
- `idx_campaign_prize (campaign_id, prize_id)`：對帳統計已發數

### 1.5 `user_coupon` 用戶券

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | userCouponId |
| `user_id` | BIGINT | |
| `campaign_id` / `prize_id` / `participation_id` | BIGINT | |
| `coupon_name` | VARCHAR(100) | 發放時複製 |
| `coupon_type` / `face_value` / `discount_percent` / `min_spend` / `max_discount` | 同 campaign_prize | 發放時複製（券規格不受之後修改影響） |
| `valid_from` / `valid_to` | DATETIME(3) | 發放時計算出的實際有效期 |
| `status` | VARCHAR(16) | `AVAILABLE`、`USED`、`EXPIRED`、`REVOKED`(P2) |
| `used_at` | DATETIME(3) NULL | |
| `order_id` | BIGINT NULL | |
| `expiring_notified` | TINYINT | 已發出到期提醒事件 |
| 共通欄位 | | |

索引：

- `uk_participation_prize (participation_id, prize_id)`：發獎冪等
- `idx_user_status_valid (user_id, status, valid_to)`：券包查詢
- `idx_status_valid_notified (status, valid_to, expiring_notified)`：到期掃描、到期提醒掃描
- `idx_campaign_status (campaign_id, status)`：活動核銷統計

### 1.6 `coupon_redemption` 核銷記錄

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `order_id` | BIGINT | mock 訂單 |
| `user_id` | BIGINT | |
| `order_amount` | DECIMAL(18,2) | |
| `coupon_ids` | JSON | 訂單使用的券 |
| `result` | VARCHAR(16) | `SUCCESS`、`FAILED` |
| `fail_reason` | VARCHAR(64) NULL | `STACKING_VIOLATION`、`MIN_SPEND_NOT_MET`、`COUPON_NOT_AVAILABLE`、`COUPON_EXPIRED`、`NOT_OWNER` |
| `created_at` | DATETIME(3) | |

索引：`uk_order (order_id)`（核銷事件冪等）、`idx_user_created (user_id, created_at)`。

### 1.7 `blacklist` 黑名單

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `type` | VARCHAR(16) | `USER`、`IP`、`DEVICE` |
| `value` | VARCHAR(64) | |
| `reason` | VARCHAR(500) | |
| `expire_at` | DATETIME(3) NULL | NULL＝永久 |
| `created_by` | VARCHAR(64) | |
| 共通欄位 | | |

索引：`uk_type_value (type, value)`、`idx_expire_at (expire_at)`。移除黑名單為實體刪除（稽核記錄於 `audit_log`）。

### 1.8 `reconcile_report` 對帳報告

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `campaign_id` | BIGINT | |
| `trigger_type` | VARCHAR(16) | `SCHEDULED`、`CAMPAIGN_END`、`MANUAL` |
| `window_end` | DATETIME(3) | 本次比對的資料截止時間（now − 2 分鐘） |
| `journal_checked` | INT | 檢查的流水筆數 |
| `journal_repaired` | INT | 補寫參與記錄筆數 |
| `journal_reverted` | INT | 回補 Redis 筆數（少賣） |
| `prize_diffs` | JSON | 每個獎品：`{prizeId, redisIssued, dbIssued, pending, action}` |
| `budget_diff` | DECIMAL(18,2) | |
| `user_count_fixed` | INT | 修正的用戶計數筆數 |
| `status` | VARCHAR(16) | `CONSISTENT`、`FIXED`、`UNDERSOLD`、`FAILED` |
| `created_at` | DATETIME(3) | |

索引：`idx_campaign_created (campaign_id, created_at)`。

### 1.9 `audit_log` 管理端操作稽核（P1）

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `actor_id` / `actor_role` | VARCHAR(64) / VARCHAR(16) | |
| `action` | VARCHAR(64) | 例：`CAMPAIGN_APPROVE`、`BLACKLIST_ADD` |
| `resource_type` / `resource_id` | VARCHAR(32) / VARCHAR(64) | |
| `detail` | JSON | 變更前後摘要 |
| `trace_id` | VARCHAR(64) | |
| `created_at` | DATETIME(3) | |

索引：`idx_resource (resource_type, resource_id, created_at)`、`idx_actor_created (actor_id, created_at)`。reach、audience 也有同結構的 `audit_log`。

### 1.10 `campaign_setting` 系統參數

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `setting_key` | VARCHAR(64) | 例：`free_shipping_cost`（預設 60.00）、`participation_user_qps`（預設 2） |
| `setting_value` | JSON | |
| `updated_by` | VARCHAR(64) | |
| 共通欄位 | | |

索引：`uk_setting_key (setting_key)`。

---

## 2. mkt_audience

```mermaid
erDiagram
    tag_definition ||--o{ user_tag_value : "custom values"
    user_profile ||--o{ user_tag_value : has
    user_profile ||--o{ user_behavior_daily : aggregates
    audience ||--|{ audience_version : versions
    audience ||--o{ audience_snapshot : snapshots
    audience_snapshot ||--o{ audience_snapshot_member : members
    audience ||--o{ audience_reference : "referenced by"
    user_sync_job
```

### 2.1 `tag_definition` 標籤定義

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `code` | VARCHAR(64) | 例：`member_level`；規則：`^[a-z][a-z0-9_]{1,63}$` |
| `name` | VARCHAR(100) | |
| `description` | VARCHAR(500) NULL | |
| `category` | VARCHAR(16) | `ATTRIBUTE`、`BEHAVIOR` |
| `data_type` | VARCHAR(16) | `STRING`、`NUMBER`、`BOOLEAN`、`DATE`、`ENUM` |
| `enum_values` | JSON NULL | ENUM 的可選值（有序時依順序） |
| `ordered` | TINYINT | ENUM 是否有序（會員等級） |
| `source` | VARCHAR(16) | `PROFILE`（`user_profile` 欄位）、`DERIVED`（計算，例：`age`、`is_new_customer`）、`CUSTOM`（`user_tag_value`）、`EVENT`（行為事件類型） |
| `builtin` | TINYINT | 內建標籤不可刪除、不可修改型別 |
| `status` | VARCHAR(16) | `ACTIVE`、`DISABLED` |
| 共通欄位 | | |

索引：`uk_code (code)`。內建標籤（PRD 6.9.3）與行為事件類型由 Flyway 以 seed 資料建立。

### 2.2 `user_profile` 用戶屬性副本

| 欄位 | 型別 | 說明 |
|---|---|---|
| `user_id` | BIGINT PK | 上游用戶 ID |
| `member_level` | VARCHAR(16) | |
| `gender` | VARCHAR(1) | `M`／`F`／`U` |
| `birth_date` | DATE NULL | `age` 由此計算 |
| `city` | VARCHAR(32) NULL | |
| `register_at` | DATETIME(3) | `register_date`、`is_new_customer` 由此計算 |
| `total_order_count` | INT | 消費 `ORDER_PAID` 累加 |
| `first_paid_at` / `last_paid_at` | DATETIME(3) NULL | |
| `source_updated_at` | DATETIME(3) | 上游事件時間；較舊的事件不覆蓋較新的資料（防亂序） |
| 共通欄位 | | |

索引：`idx_register_at (register_at)`。

### 2.3 `user_tag_value` 自訂標籤值

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `user_id` | BIGINT | |
| `tag_code` | VARCHAR(64) | |
| `value_string` | VARCHAR(255) NULL | STRING／ENUM |
| `value_number` | DECIMAL(18,4) NULL | NUMBER |
| `value_bool` | TINYINT NULL | BOOLEAN |
| `value_date` | DATE NULL | DATE |
| 共通欄位 | | |

索引：`uk_user_tag (user_id, tag_code)`、`idx_tag (tag_code)`。

### 2.4 `user_behavior_daily` 行為日聚合

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `user_id` | BIGINT | |
| `event_type` | VARCHAR(32) | `PAGE_VIEW`、`CART_ADD`、`ORDER_PAID`、`LOGIN`、`CAMPAIGN_PARTICIPATED` |
| `biz_date` | DATE | 業務日 |
| `event_count` | INT | |
| `amount_sum` | DECIMAL(18,2) | `ORDER_PAID` 金額；其他為 0 |
| 共通欄位 | | |

索引：`uk_user_event_date (user_id, event_type, biz_date)`（`INSERT … ON DUPLICATE KEY UPDATE event_count = event_count + 1`）、`idx_biz_date (biz_date)`（清除 90 天前資料，P2）。

> 累加不是天然冪等，因此行為消費端在同一交易中寫入 `mq_consume_record(eventId)`（`CAMPAIGN_PARTICIPATED` 以 `participationId` 為 key）。`ORDER_PAID` 同一交易另外更新 `user_profile.total_order_count`、`first_paid_at`、`last_paid_at`；用戶副本還沒有該用戶時拋出可重試例外，等註冊事件先到。

### 2.5 `audience` 人群

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `name` | VARCHAR(100) | |
| `description` | VARCHAR(500) NULL | |
| `type` | VARCHAR(16) | `STATIC`、`DYNAMIC` |
| `origin` | VARCHAR(16) | `RULE`、`IMPORT`（CSV 匯入，P1；匯入的人群沒有規則樹，只有快照） |
| `status` | VARCHAR(16) | `ACTIVE`、`DISABLED` |
| `current_version` | INT NULL | IMPORT 為 NULL |
| `latest_snapshot_id` | BIGINT NULL | 最新 COMPLETED 快照 |
| `created_by` | VARCHAR(64) | |
| `deleted` | TINYINT | 有引用時不可刪 |
| 共通欄位 | | |

索引：`idx_status_created (status, created_at)`。

### 2.6 `audience_version` 條件版本（不可變）

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `audience_id` | BIGINT | |
| `version_no` | INT | 1, 2, 3… |
| `rule_tree` | JSON | 規則樹（格式見 [03-api §2.3](03-api.md#23-規則樹格式)） |
| `leaf_count` / `depth` | INT | 儲存時計算 |
| `created_by` | VARCHAR(64) | |
| `created_at` | DATETIME(3) | |

索引：`uk_audience_version (audience_id, version_no)`。只有 INSERT，沒有 UPDATE／DELETE。

### 2.7 `audience_snapshot` 快照

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | snapshotId |
| `audience_id` | BIGINT | |
| `version_no` | INT NULL | 計算時使用的版本（IMPORT 為 NULL） |
| `purpose` | VARCHAR(16) | `MANUAL`、`TASK`（DYNAMIC 人群於任務執行時產生）、`IMPORT` |
| `status` | VARCHAR(16) | `PENDING`、`RUNNING`、`COMPLETED`、`FAILED` |
| `total_count` | INT | |
| `scanned_users` | INT | 進度 |
| `heartbeat_at` | DATETIME(3) NULL | RUNNING 心跳 |
| `error_message` | VARCHAR(1024) NULL | |
| `started_at` / `finished_at` | DATETIME(3) NULL | |
| `expire_at` | DATETIME(3) NULL | 完成（含 FAILED）後 30 天；被引用時不清除 |
| `created_by` | VARCHAR(64) | 管理者 ID；任務快照為 `reach-service` |
| 共通欄位 | | |

索引：`idx_audience_created (audience_id, created_at)`、`idx_status_heartbeat (status, heartbeat_at)`、`idx_expire_at (expire_at)`（清除排程）。

`idx_status_heartbeat` 只用於不加鎖的查詢（找出待認領與逾時的快照）；所有寫入都以主鍵 `WHERE id = ?` 進行，不以這個索引做範圍 UPDATE，避免與認領的加鎖順序相反而死結（2026-11-30）。

> 計算方式：PENDING → RUNNING 是條件更新，計算時另持有 `mkt:audience:lock:snapshot:{id}`，所以多副本不會同時計算同一個快照；重新計算前先刪除已寫入的成員。最新快照過期被清除時，`audience.latest_snapshot_id` 一併清空（STATIC 人群需重新產生快照才能被新的引用選擇）。

### 2.8 `audience_snapshot_member` 快照成員

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `snapshot_id` | BIGINT | |
| `user_id` | BIGINT | |

索引：`uk_snapshot_user (snapshot_id, user_id)`：成員判斷（點查）與游標分頁（`WHERE snapshot_id=? AND user_id > ? ORDER BY user_id LIMIT ?`）共用。

### 2.9 `audience_reference` 人群引用

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `audience_id` | BIGINT | |
| `ref_type` | VARCHAR(32) | `CAMPAIGN`、`REACH_TASK` |
| `ref_id` | BIGINT | 活動或任務 ID |
| `version_no` | INT NULL | 鎖定的版本 |
| `snapshot_id` | BIGINT NULL | 鎖定的快照 |
| `active` | TINYINT | 引用方結束（活動結束、任務完成）後由引用方釋放 |
| 共通欄位 | | |

索引：`uk_ref (ref_type, ref_id)`（重複鎖定為 upsert；活動改了人群後重新提交時，引用會改指向新人群）、`idx_audience_active (audience_id, active)`（刪除檢查）、`idx_snapshot_active (snapshot_id, active)`（快照清除檢查）。

### 2.10 `user_sync_job` 全量同步任務

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `status` | VARCHAR(16) | `PENDING`、`RUNNING`、`COMPLETED`、`FAILED` |
| `cursor_id` | BIGINT | 已同步到的 user_id（`CURSOR` 是 MySQL 保留字，所以不用 `cursor`）；中斷後從這裡繼續 |
| `synced_count` | INT | |
| `heartbeat_at` | DATETIME(3) NULL | RUNNING 心跳；超過 5 分鐘沒有更新可被接手 |
| `error_message` | VARCHAR(1024) NULL | |
| `started_at` / `finished_at` | DATETIME(3) NULL | |
| `created_by` | VARCHAR(64) | |
| 共通欄位 | | |

索引：`idx_status (status)`。同一時間只會有一個 PENDING／RUNNING 任務（建立時檢查，回 `20040`）。

### 2.11 `audit_log`

與 campaign 相同結構（1.9），記錄標籤、人群、快照、匯入、全量同步等管理端寫入操作。

---

## 3. mkt_reach

```mermaid
erDiagram
    message_template ||--o{ reach_task : uses
    reach_task ||--o{ reach_execution : runs
    reach_execution ||--o{ reach_shard : splits
    reach_task ||--o{ reach_message : sends
    reach_message ||--o| reach_conversion : converts
    reach_setting
    user_subscription
```

### 3.1 `message_template` 模板

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `name` | VARCHAR(100) | |
| `channel` | VARCHAR(16) | `APP_PUSH`、`SMS`、`EMAIL`、`IN_APP` |
| `title` | VARCHAR(200) NULL | APP_PUSH／EMAIL 主旨／IN_APP |
| `content` | TEXT | EMAIL 為 HTML |
| `link` | VARCHAR(500) NULL | APP_PUSH／IN_APP 跳轉連結，可含變數 |
| `variables` | JSON | 儲存時解析出的變數名稱清單 |
| `status` | VARCHAR(16) | `ACTIVE`、`DISABLED` |
| `created_by` | VARCHAR(64) | |
| `deleted` | TINYINT | 被未結束的任務引用時不可刪除 |
| 共通欄位 | | |

索引：`idx_channel_status (channel, status)`。

### 3.2 `reach_task` 觸達任務

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `name` | VARCHAR(100) | |
| `task_type` | VARCHAR(16) | `SCHEDULED`、`EVENT` |
| `channel` | VARCHAR(16) | |
| `template_id` | BIGINT | |
| `params` | JSON | 任務參數（例：`campaignName`、`link`） |
| `status` | VARCHAR(16) | SCHEDULED：`DRAFT`、`SCHEDULED`、`RUNNING`、`PAUSED`、`COMPLETED`、`CANCELLED`、`FAILED`；EVENT：`DRAFT`、`ACTIVE`、`PAUSED`、`ENDED` |
| `audience_id` | BIGINT NULL | SCHEDULED 必填；EVENT 選填（人群過濾） |
| `audience_type` | VARCHAR(16) NULL | |
| `audience_version` | INT NULL | 排程／啟用時鎖定 |
| `audience_snapshot_id` | BIGINT NULL | STATIC 人群於排程時鎖定的快照 |
| `schedule_at` | DATETIME(3) NULL | SCHEDULED；「立即發送」時為排程當下 |
| `quiet_policy` | VARCHAR(16) | `DEFER`（預設）、`SKIP` |
| `message_ttl_minutes` | INT | 訊息有效期，預設 1440 |
| `conversion_goal` | VARCHAR(32) | `NONE`、`CAMPAIGN_PARTICIPATION`、`ORDER_PAID` |
| `goal_campaign_id` | BIGINT NULL | 目標為 CAMPAIGN_PARTICIPATION 時必填；也用於活動下線連動（RCH-021） |
| `trigger_type` | VARCHAR(32) NULL | `CART_ABANDONED`、`COUPON_EXPIRING`、`USER_REGISTERED`(P1) |
| `trigger_config` | JSON NULL | `CART_ABANDONED`：`{delayMinutes}`；`COUPON_EXPIRING`：`{campaignId?}` |
| `cooldown_hours` | INT NULL | EVENT，預設 24（1–168） |
| `active_from` / `active_to` | DATETIME(3) NULL | EVENT 生效期間 |
| `created_by` | VARCHAR(64) | |
| `deleted` | TINYINT | 只有 DRAFT 可刪 |
| 共通欄位 | | |

索引：`idx_status_schedule (status, schedule_at)`、`idx_type_status_trigger (task_type, status, trigger_type)`、`idx_goal_campaign (goal_campaign_id)`。

### 3.3 `reach_execution` 執行批次

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | executionId |
| `task_id` | BIGINT | |
| `status` | VARCHAR(16) | `PREPARING`（等待快照）、`DISPATCHING`（建立分片中）、`RUNNING`（分片處理中）、`COMPLETED`、`FAILED`、`CANCELLED` |
| `snapshot_id` | BIGINT NULL | 實際使用的快照 |
| `target_count` | INT | 快照人數 |
| `shard_total` / `shard_done` | INT | |
| `dispatch_cursor` | BIGINT | 已建立分片的最後一個 user_id |
| `dispatch_finished` | TINYINT | 分片是否已全部建立 |
| `error_message` | VARCHAR(1024) NULL | |
| `started_at` / `finished_at` | DATETIME(3) NULL | |
| 共通欄位 | | |

索引：`uk_task (task_id)`（定時任務只會有一個批次，防止多副本重複建立）、`idx_status (status)`。

### 3.4 `reach_shard` 分片

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `execution_id` | BIGINT | |
| `shard_no` | INT | 從 1 起算 |
| `start_after` | BIGINT NULL | 讀取這一片時的快照游標（不含），暫停後繼續時以它從快照重建用戶清單 |
| `user_count` | INT | |
| `status` | VARCHAR(16) | `PENDING`、`DONE`、`SUSPENDED`（暫停中，P1） |
| `processed_at` | DATETIME(3) NULL | |
| 共通欄位 | | |

索引：`uk_execution_shard (execution_id, shard_no)`、`idx_execution_status (execution_id, status)`。

> 分片的用戶 ID 清單只放在 MQ 訊息與 outbox payload 中，不另外存表；暫停後繼續時以 `start_after`＋`user_count` 從快照重建。

### 3.5 `reach_message` 觸達訊息

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | messageId，也作為通道商的 client reference 與追蹤參數 |
| `task_id` | BIGINT | |
| `execution_id` | BIGINT NULL | 事件任務為 NULL |
| `dedup_key` | VARCHAR(128) | 批量：`B:{executionId}:{userId}`；加購：`E:{taskId}:{userId}:{t0 epoch 分鐘}`；券到期：`E:{taskId}:{userCouponId}` |
| `user_id` | BIGINT | |
| `channel` | VARCHAR(16) | |
| `status` | VARCHAR(16) | `PENDING`、`DEFERRED`、`SENT`、`DELIVERED`、`OPENED`、`CLICKED`、`FAILED`、`SKIPPED` |
| `status_rank` | TINYINT | PENDING/DEFERRED=0、SENT=1、DELIVERED=2、OPENED=3、CLICKED=4；FAILED／SKIPPED=9（終態）。回執以 rank 只進不退 |
| `skip_reason` | VARCHAR(32) NULL | PRD 6.11 的原因，另加 `TASK_CANCELLED`（README C6） |
| `fail_reason` | VARCHAR(255) NULL | |
| `title` / `content` / `link` | VARCHAR(200) / TEXT / VARCHAR(600) NULL | 替換後內容（站內信直接使用；其他通道供稽核） |
| `plan_send_at` | DATETIME(3) | 預計發送時間（有效期起算點） |
| `expire_at` | DATETIME(3) | |
| `deferred_until` | DATETIME(3) NULL | 勿擾延後的目標時間 |
| `freq_counted` | TINYINT | 已計入頻控 |
| `freq_biz_date` | DATE NULL | 計入哪一天（回補用） |
| `retry_count` | TINYINT | |
| `next_retry_at` | DATETIME(3) NULL | |
| `provider_msg_id` | VARCHAR(64) NULL | |
| `sent_at` / `delivered_at` / `opened_at` / `clicked_at` | DATETIME(3) NULL | |
| `converted` | TINYINT | 是否已有轉換 |
| `read_at` | DATETIME(3) NULL | 站內信已讀 |
| 共通欄位 | | |

索引：

- `uk_dedup_key (dedup_key)`：去重
- `idx_task_status (task_id, status)`：任務報表彙總、明細查詢
- `idx_execution_status (execution_id, status)`：分片恢復
- `idx_user_clicked (user_id, clicked_at)`：轉換歸因找最近點擊
- `idx_user_channel_created (user_id, channel, created_at)`：站內信收件匣
- `idx_status_deferred (status, deferred_until)`：延後訊息補償掃描
- `idx_status_next_retry (status, next_retry_at)`：重試補償掃描

### 3.6 `reach_conversion` 轉換

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `message_id` / `task_id` / `user_id` | BIGINT | |
| `conversion_type` | VARCHAR(32) | `CAMPAIGN_PARTICIPATION`、`ORDER_PAID` |
| `ref_id` | BIGINT | participationId 或 orderId |
| `amount` | DECIMAL(18,2) | ORDER_PAID 的訂單金額；參與為 0 |
| `converted_at` | DATETIME(3) | 轉換事件時間 |
| `created_at` | DATETIME(3) | |

索引：`uk_type_ref (conversion_type, ref_id)`（一個轉換事件只歸因一次）、`idx_task (task_id)`、`idx_message (message_id)`。

> 一則訊息的「轉換數」只計第一次（`reach_message.converted`）；同一訊息後續的轉換仍寫入本表，供 P1「金額累計」使用。

### 3.7 `reach_setting` 全域設定

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `setting_key` | VARCHAR(64) | `frequency_cap`、`quiet_hours`、`channel_rate_limit` |
| `setting_value` | JSON | 例：`{"global":3,"APP_PUSH":2,"SMS":1,"EMAIL":1,"IN_APP":5}`、`{"start":"22:00","end":"08:00","channels":["APP_PUSH","SMS"],"deferJitterMinutes":30}` |
| `updated_by` | VARCHAR(64) | |
| 共通欄位 | | |

索引：`uk_setting_key (setting_key)`。預設值由 Flyway seed。

### 3.8 `user_subscription` 訂閱偏好（P1）

| 欄位 | 型別 | 說明 |
|---|---|---|
| `id` | BIGINT PK | |
| `user_id` | BIGINT | |
| `channel` | VARCHAR(16) | |
| `subscribed` | TINYINT | 0＝已退訂 |
| 共通欄位 | | |

索引：`uk_user_channel (user_id, channel)`。沒有記錄代表訂閱中；`SMS`、`EMAIL` 的行銷同意以 mock 會員資料的 `marketingConsent` 為準。

---

## 4. mkt_mock

| 表 | 主要欄位 | 索引 |
|---|---|---|
| `mock_user` | `id`(PK，userId)、`nickname`、`phone`、`email`、`push_token`、`member_level`、`gender`、`birth_date`、`city`、`register_at`、`marketing_consent_sms`、`marketing_consent_email`、共通欄位 | `idx_register_at` |
| `mock_order` | `id`、`user_id`、`amount`、`coupon_ids`(JSON)、`paid_at`、`created_at` | `idx_user_paid (user_id, paid_at)` |
| `mock_channel_record` | `id`、`channel`、`message_id`、`recipient`（遮罩後）、`title`、`content`、`result`(`ACCEPTED`／`REJECTED`)、`delivery_result`、`created_at` | `uk_channel_message (channel, message_id)`、`idx_created` |
| `mock_channel_config` | `channel`(PK)、`latency_ms`、`failure_rate`、`delivery_failure_rate`、`qps_limit`、`receipt_max_delay_ms`、`updated_at` | — |

> mock-service 是模擬元件，`mock_channel_config` 以通道代碼為主鍵（固定 3 筆：`APP_PUSH`、`SMS`、`EMAIL`；`IN_APP` 是平台內部通道），是本文件中唯一不使用 Snowflake 主鍵的表。

---

## 5. 容量估算【假設】

| 表 | 本機驗收規模 | 生產規模（年） | 說明 |
|---|---|---|---|
| `participation` | 10 萬 | 約 5,000 萬 | 保留 1 年；超過時依月份分區（P2） |
| `user_coupon` | 10 萬 | 約 3,000 萬 | |
| `audience_snapshot_member` | 單快照 10 萬 | 單快照 200 萬，保留 30 天 | 清除過期快照時分批刪除 |
| `user_behavior_daily` | 約 50 萬 | 約 5 億（90 天） | 生產需分區或改用 OLAP（範圍外） |
| `reach_message` | 10 萬／任務 | 約 3 億（90 天） | 生產需依月份分區（P2） |
