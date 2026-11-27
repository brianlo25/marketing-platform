# 專案進度

最後更新：2026-11-27

## 目前階段

**Phase 2 – M2 參與與發獎**：已完成並 commit；依使用者指示（完成 DoD 即 commit 並繼續），接著進行 M3。

| 階段 | 狀態 |
|---|---|
| Phase 1-1 PRD | ✅ v1.1（v1.0 確認；v1.1 納入設計釐清 C1–C9） |
| Phase 1-2 設計（`docs/design/`、ADR 0001–0007） | ✅ 已確認 |
| M0 專案骨架 | ✅ 已確認 |
| M1 活動 CRUD、狀態機、審核、預熱 | ✅ 完成 |
| M2 參與、扣庫存、冪等、防刷、落庫、對帳、發獎 | ✅ 完成 |
| M3–M8 | 未開始 |

## 已完成

### M2（2026-11-27）

- **參與流程**（PRD 6.2 順序）：冪等 → 狀態與時間 → 黑名單（USER／IP／DEVICE）→ 用戶級限流（每用戶每活動每秒 2 次，可設定）→ 門檻（Feign 呼叫 audience，timeout＋熔斷，失敗一律拒絕 11014）→ 互斥群組 → 預檢（總限額、領券庫存）→ 抽獎（服務端 SecureRandom）→ RocketMQ 交易訊息，本地交易＝`participate.lua` 原子檢查限額／庫存／預算並扣減、寫流水。
- **玩法策略**（CMP-101）：`COUPON_CLAIM`、`LOTTERY` 各自負責設定驗證與抽獎；抽中但庫存或預算不足的獎品視為未中獎。
- **冪等**（CMP-404）：最終結果與確定性的拒絕保存 24 小時並重放；暫時性錯誤釋放 key；DB `uk_user_idem` 兜底。
- **落庫與發獎**：`GID_CAMPAIGN_PERSIST` 依流水寫入參與記錄，WIN 同交易寫 `MKT_REWARD_GRANT` outbox；`GID_CAMPAIGN_REWARD` 冪等發券（`uk_participation_prize`）；固定區間與「發放後 N 天到第 N 天 23:59:59」兩種有效期；指標 `mkt_reward_grant_seconds`。
- **交易訊息回查**：流水存在 → COMMIT；超過 10 秒仍沒有 → ROLLBACK。
- **對帳**（CMP-305）：每 5 分鐘、活動結束時、手動；補寫遺失的參與記錄並發券、衝突時回補 Redis（記為少賣）、比對已發數量與預算（只會調低 Redis）、補回用戶計數、回寫 `issued_count`、產生報告與 `mkt_reconcile_diff_total`。
- **預熱重建**：Redis 遺失時以「總庫存 − DB 已發」重建並先載入用戶計數，不會超賣。
- **營運功能**：追加庫存、延後結束時間（只限 RUNNING）、黑名單管理（DB 為準，每分鐘重建 Redis，變更時立即同步）、系統參數 API、參與記錄與用戶券查詢、對帳報告查詢、券到期排程（每小時）。
- **用戶端 API**：活動資訊（含剩餘次數）、參與、我的參與記錄、我的券包（游標分頁）。
- **common**：`UserPrincipal`、MQ 消費基底（信封、trace 還原、重試、最後一次或不可重試時寫入 `mq_dead_letter`）、DLQ 管理 API（查詢、詳情、重送、忽略、Outbox `FAILED` 重送）。
- **mock-service**：`mkt_mock.mock_user`，產生會員（可固定等級、註冊天數）與修改屬性，送出 `USER_REGISTERED`／`USER_PROFILE_UPDATED`（事件不含聯絡資訊；查詢回應遮罩）。
- **audience-service**：`user_profile` 副本（依事件時間防亂序）、`POST /internal/v1/eligibility/check`（用戶存在、等級、新客；Redis 快取 60 秒，事件到達時清除）。
- **PRD v1.2**：AUD-002 的事件同步提前到 M2（等級、新客門檻需要用戶屬性）。
- **測試**：`mvn clean verify` 通過，共 211 個測試、0 失敗（common 52＋11、gateway 2、campaign 86＋36、audience 7＋7、reach 5、mock 5），約 6 分鐘。
  - **超賣測試**：庫存 100、1,000 個不同用戶併發參與 → 恰好 100 個成功、900 個「已搶完」，Redis 剩餘 0，DB 參與記錄與券各 100 筆。
  - 參與端到端（交易訊息 → 落庫 → 發券入券包）、冪等重放、限額、抽獎降級與每日限額、限流、黑名單（用戶／裝置）、互斥群組、門檻（真實 Feign 呼叫 stub，含 fail-closed 與 key 釋放）、活動未開始的暫時性錯誤。
  - 對帳四種情境（補寫遺失記錄並發券、衝突回補、Redis 遺失扣減時調低、多扣時只記少賣）、用戶計數修正、追加庫存與延後結束（含版本衝突與 Redis 撤回）、DLQ（不可重試訊息入 DLQ、查詢、重送、忽略、Outbox 重送）、系統參數驗證。
  - 單元：抽獎機率與分布、有效期、對帳決策、流水格式、交易回查、消費重試與 DLQ 判斷、門檻規則。
  - mock 會員事件、audience 事件同步（含亂序保護與快取清除）與門檻判斷。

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

- M3 人群：標籤、規則樹、靜態快照、動態判斷、條件版本化，以及活動人群門檻（CMP-203）串接。

## 下一步

1. **M3**：標籤定義（內建標籤 seed）、行為日聚合（`MKT_USER_EVENT`、`MKT_CAMPAIGN_PARTICIPATED`）、規則樹驗證與記憶體判斷（ADR-0007）、人群 CRUD 與版本、快照計算、動態判斷、人群引用 API；campaign 把 `UnavailableAudienceReferenceAdapter` 換成 Feign adapter，eligibility 加上人群判斷；全量同步（`/internal/v1/users`）。

## 已知問題

- **本機 TLS**：這台機器的 JVM 無法驗證 Maven Central 的憑證（疑似防毒或代理程式攔截），以 `MAVEN_OPTS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` 執行 Maven；本機設定，不寫進 repo。
- **本機 port 衝突**：原生 `redis-server` 佔用 `127.0.0.1:6379`，本機 `deploy/.env` 把 compose 的 Redis 改到 16379。
- **本機 Docker 磁碟 I/O 很慢**：compose 的 MySQL 初始化約 4–5 分鐘；測試容器用 tmpfs，不受影響。
- **有人群門檻的活動暫時無法提交**（10010）；audience 的門檻判斷收到人群參數時回 503。M3 解除。
- **新客的「沒有已付款訂單」**：`total_order_count` 由 `ORDER_PAID` 累加，mock 訂單在 M5 才有，目前新客只看註冊 30 天內。
- **延後結束時間後 Redis 更新失敗**：DB 已更新但 Redis `meta.endAt` 仍為舊值時，參與會在舊時間停止（只會提早、不會延後）；需由 ADMIN 執行手動預熱（`/preheat`）修正。之後可讓生命週期排程一併同步 `endAt`。
- **本地交易結果不明的極端情況**：Lua 逾時但其實稍後執行成功時，用戶會看到「系統忙碌」而參與仍落庫（ADR-0002 實作補充）。
- 活動成效統計（CMP-310）、券到期提醒（CMP-308）、核銷（CMP-309）在 M5。
- `RocketMqContainer` 讓 broker 宣告 Docker 主機位址；遠端 Docker（非本機）時 `mqadmin` 從容器內連回該位址可能失敗，CI 若使用遠端 Docker 需調整。
- Spring Cloud Kubernetes 尚未加入：本機以 `spring.cloud.discovery.client.simple.instances` 指定 audience 位址（`MKT_AUDIENCE_URL`），K8s 服務發現在 M7。
- mock-service 採用簡化的套件結構（模擬元件，不套用四層架構）。
