# 專案進度

最後更新：2026-11-27

## 目前階段

**Phase 2 – M1 活動管理**：已完成並 commit；依使用者指示（完成 DoD 即 commit 並繼續），接著進行 M2。

| 階段 | 狀態 |
|---|---|
| Phase 1-1 PRD | ✅ v1.1（v1.0 確認；v1.1 納入設計釐清 C1–C9） |
| Phase 1-2 設計（`docs/design/`、ADR 0001–0007） | ✅ 已確認 |
| M0 專案骨架 | ✅ 已確認 |
| M1 活動 CRUD、狀態機、審核、預熱 | ✅ 完成 |
| M2–M8 | 未開始 |

## 已完成

### M1（2026-11-27）

- **marketing-common**
  - 管理端身分：`X-Admin-Id`／`X-Admin-Role` 解析、`AdminPrincipal` 參數注入、`@RequireRole`（`ADMIN ⊇ APPROVER ⊇ OPERATOR`）；`/api/v1/admin/**` 沒有身分一律 401（90001），角色不足 403（90002）。
  - `MqEnvelope`、Outbox writer（必須在交易內）＋relay：提交後立即送出、每秒掃描補送、以 `next_retry_at` 比較後設定的方式認領、指數退避、10 次後 `FAILED`、`SENT` 保留 3 天；送出時帶 `traceparent`；指標 `mkt_outbox_pending`、`mkt_outbox_send_total`。
  - 管理端稽核 `audit_log` 寫入與 `GET /api/v1/admin/audit-logs`（ADMIN）。
  - 管理端建立類 API 冪等（`Idempotency-Key` 選填，Redis 保存 24 小時，失敗釋放）。
  - `JobLock`（Redisson；client 依 `RedisConnectionDetails` 建立，Spring Data Redis 仍用 Lettuce）。
  - test-jar：`RocketMqContainer`（namesrv＋broker 單一容器、可建立指定類型的 topic）。
- **marketing-api**：`CampaignStatusChangedEvent`、`CampaignBrief`、人群引用 DTO。
- **campaign-service**
  - Flyway `V2__create_campaign_tables.sql`：`campaign`、`campaign_prize`、`campaign_status_log`、`audit_log`、`campaign_setting`。
  - domain（純 Java）：`CampaignStateMachine`、`Campaign` 聚合（建立、編輯、刪除、提交、撤回、核准、駁回、下線、開始、結束）、`CampaignSubmitValidator`（PRD 6.1 規則 6，一次回傳全部違規）、`UnitCostPolicy`（PRD 6.4.4）。
  - 管理端 API：CRUD、列表（狀態、玩法、開始時間區間、關鍵字，LIKE 萬用字元會跳脫）、submit／withdraw／approve／reject／offline／preheat、status-logs；內部 `/internal/v1/campaigns/{id}/brief`。
  - 審核：禁止自己核准（10005）、只有提交者能撤回、核准時已過結束時間（10006）、駁回／下線必填原因；狀態變更 API 天然冪等；併發操作以狀態＋版本條件更新保證只套用一次。
  - 預熱：`preheat.lua` 寫入 meta／庫存／預算（庫存與預算只在不存在時寫入），TTL＝`endAt + 7 天`；失敗記錄為 `FAILED` 並輸出 `mkt_preheat_failed_total`。
  - 生命週期排程（每分鐘、Redisson 鎖）：開始前 10 分鐘檢查並重建預熱 → 到開始時間且預熱成功才進入 RUNNING → 到結束時間 ENDED → 以 DB 為準重新同步 Redis `meta.status`。
  - 每次狀態變更經 Outbox 送出 `MKT_CAMPAIGN_STATUS_CHANGED`（tag＝目標狀態、keys＝`{campaignId}:{toStatus}`）。
  - 人群鎖定：依指示 M1 用 stub。正式環境的佔位實作回傳 `10010`（有人群門檻的活動在 M3 前不能提交）；整合測試以 stub 驗證鎖定結果寫入活動與下線後釋放。
- **測試**：`mvn clean verify` 通過，共 116 個單元測試、49 個整合測試。
  - 單元：狀態機（全部 6 狀態 × 7 動作）、活動聚合規則、提交驗證、預算成本、管理端身分與角色、Outbox relay（認領、退避、FAILED、清除）與 writer（交易內、提交後送出）。
  - 整合（MySQL、Redis、RocketMQ 容器）：草稿 CRUD 與樂觀鎖、角色、格式與提交驗證、核准→預熱 Redis 內容與 TTL、下線即時更新 Redis、駁回／撤回、人群 stub、建立冪等、內部 brief、**8 個核准者併發只核准一次**、開始／結束排程、預熱重建不回補已扣庫存、Redis 狀態補償、**4 個排程副本併發只開始一次**、事件經 RocketMQ 收到（含 traceparent）、掃描補送；Redis 冪等與 Redisson 鎖。
- 文件同步：01-architecture（common 內容、Redisson、交易邊界、人群佔位）、02-erd（草稿可為 NULL 的欄位、outbox payload 格式）、03-api（草稿驗證、狀態變更回應、列表摘要）、04-mq（`MqEnvelope` 位置、outbox headers）、05-redis-keys（`set-status.lua`、meta 編碼）。

### M0（2026-11-27）

- Maven 多模組（Spring Boot 3.2.12、Spring Cloud 2023.0.6）、marketing-common 基礎（統一回應、錯誤碼、例外處理、Jackson 慣例、業務日、遮罩、Snowflake＋Redis 租約 worker ID）、各服務骨架與 Flyway V1、docker-compose（MySQL／Redis／RocketMQ＋topic 初始化）。詳見 git 記錄 `feat: scaffold multi-module project skeleton (M0)`。

## 進行中

- M2 參與：優惠券領取＋抽獎、Redis Lua 扣庫存、冪等、防刷、非同步落庫、對帳、發獎。

## 下一步

1. **M2**：玩法策略、`participate.lua`、交易訊息（ADR-0002）、落庫與發獎消費者、券包、黑名單、用戶級限流、參與冪等、對帳、追加庫存／延後結束、DLQ 消費基底與管理 API、`campaign-settings` API、mock-service 用戶資料；超賣併發測試。
2. M3 起把人群佔位實作換成 Feign adapter（`/internal/v1/audiences/{id}/references`）。

## 已知問題

- **本機 TLS**：這台機器的 JVM 無法驗證 Maven Central 的憑證（疑似防毒或代理程式攔截），以 `MAVEN_OPTS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` 執行 Maven；本機設定，不寫進 repo。
- **本機 port 衝突**：原生 `redis-server` 佔用 `127.0.0.1:6379`，本機 `deploy/.env` 把 compose 的 Redis 改到 16379。
- **本機 Docker 磁碟 I/O 很慢**：compose 的 MySQL 初始化約 4–5 分鐘；測試容器用 tmpfs，不受影響。
- **有人群門檻的活動暫時無法提交**（回傳 10010），M3 串接 audience-service 後解除。
- **Outbox `FAILED` 記錄的重送 API**（`/api/v1/admin/dlq/{service}/outbox/{id}/resend`）與 DLQ 管理 API 一起在 M2 實作；目前只能由 DB 將狀態改回 `NEW`。
- `campaign_setting` 已建表，但管理 API（`/api/v1/admin/campaign-settings/{key}`）在 M2 與用戶級限流一起提供；目前 `free_shipping_cost` 沒有設定時使用預設 60.00。
- `RocketMqContainer` 讓 broker 宣告 Docker 主機位址；遠端 Docker（非本機）時 `mqadmin` 從容器內連回該位址可能失敗，CI 若使用遠端 Docker 需調整。
- mock-service 尚無資料庫；Spring Cloud Kubernetes 尚未加入（第一次需要 Feign 時加入）。
