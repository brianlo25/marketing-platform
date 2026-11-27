# 設計文件（Phase 1-2）

| 項目 | 內容 |
|---|---|
| 對應 PRD | [v1.1](../PRD.md) |
| 狀態 | 已確認（2026-11-27） |
| 最後更新 | 2026-11-27 |

## 1. 文件索引

| 文件 | 內容 |
|---|---|
| [01-architecture.md](01-architecture.md) | 服務職責、模組依賴、分層、關鍵流程時序圖（活動、參與、發獎、對帳、快照、批量觸達、事件觸發、回執與轉換）、一致性、韌性、安全、可觀測性、部署 |
| [02-erd.md](02-erd.md) | 4 個 schema 的資料表、欄位、索引、容量估算 |
| [03-api.md](03-api.md) | 路由、header、回應與分頁格式、冪等、各服務 API、錯誤碼 |
| [04-mq.md](04-mq.md) | Topic、Tag、Consumer Group、訊息格式、消費冪等、Outbox relay、交易訊息 |
| [05-redis-keys.md](05-redis-keys.md) | Redis key、型別、TTL、Lua 腳本、記憶體估算 |

## 2. 架構決策（ADR）

| ADR | 決定 | 需要確認的點 |
|---|---|---|
| [0001](../adr/0001-outbox-for-db-change-events.md) | DB 變更事件一律走 Outbox 表＋relay | — |
| [0002](../adr/0002-participation-with-transactional-message.md) | 參與流程用 RocketMQ 交易訊息，Lua 扣減作為本地交易，回查扣減流水 | — |
| [0003](../adr/0003-scheduling-task-table-and-timer-message.md) | 任務級排程用「任務表＋排程掃描」；單則延遲（勿擾、重試、加購檢查）用 RocketMQ 5 定時訊息，並以掃描補償 | — |
| [0004](../adr/0004-snowflake-worker-id-via-redis-lease.md) | Snowflake worker ID 由 Redis 租約分配 | — |
| [0005](../adr/0005-application-level-dlq.md) | DLQ 以各服務的 `mq_dead_letter` 表實作查詢與重送，原生 `%DLQ%` 作最後防線 | — |
| [0006](../adr/0006-jwt-with-spring-security-oauth2-jose.md) | JWT 使用 Spring Security OAuth2 Resource Server／JOSE（Nimbus） | 新增依賴已獲同意 |
| [0007](../adr/0007-audience-rule-evaluation-in-memory.md) | 規則樹統一在 Java 記憶體中判斷，快照以游標分頁載入資料 | — |

## 3. 對 PRD 的釐清（待確認）

設計過程中發現 PRD 沒有寫清楚、需要做出選擇的地方。使用者已於 2026-11-27 全部同意，並已寫回 PRD v1.1。

| # | 項目 | PRD 原文 | 設計選擇 | 理由 |
|---|---|---|---|---|
| C1 | 互斥群組的「成功參與」 | 6.7.6「成功參與其中一個後」 | 只有**獲得獎品（WIN）**才佔用互斥名額；抽獎未中獎不佔用 | 抽獎沒中卻被排除在其他活動之外，對用戶不合理 |
| C2 | 轉換歸因的範圍 | 6.17.2「最近一次被點擊的觸達訊息」 | 在 72 小時窗口內，找「已點擊，**且任務的轉換目標與此事件相符**」的最近一則訊息（目標 `CAMPAIGN_PARTICIPATION` 時，必須是任務關聯的活動） | 否則一次付款可能被歸因到沒有設定 `ORDER_PAID` 目標的任務，報表上無法解釋 |
| C3 | 抽獎未中獎是否算轉換 | 6.17.3「成功參與任務關聯的活動」 | 算（`MISS` 也是一次成功參與） | 與 6.5.3「未中獎也計入參與次數」一致 |
| C4 | IN_APP 站內信 | RCH-007「4 個通道由 mock-service 模擬」 | 站內信是平台內部通道：寫入訊息即為送達，不呼叫 mock；其他 3 個通道由 mock 模擬 | 站內信收件匣本來就在 reach-service（RCH-014）；也讓「10 萬人 5 分鐘」的驗收目標可行 |
| C5 | 自訂標籤的值從哪裡來 | AUD-001 只有「標籤定義管理」 | 新增 `PUT /admin/tags/{code}/values` 批次寫入自訂標籤值；內建標籤的值仍來自 mock 會員資料與行為事件 | 沒有這個 API，新建的自訂標籤無法在規則中使用 |
| C6 | 觸達任務取消後的訊息 | 6.11 沒有對應的跳過原因 | 新增跳過原因 `TASK_CANCELLED` | 報表需要區分「被取消」與其他跳過原因 |
| C7 | 冪等 key 遇到暫時性錯誤 | CMP-404「相同 key 回傳第一次的結果」 | 確定性結果（WIN、MISS、已搶完、超過限額等）保存 24 小時；暫時性錯誤（限流、系統忙碌、依賴服務不可用）不保存，允許同一個 key 重試 | 否則用戶網路重試時會一直拿到「系統忙碌」 |
| C8 | 行為條件「近 N 天」 | 6.9.2 | 含今天在內的 N 個業務日 | 明確定義邊界，方便測試 |
| C9 | 內部 API 路徑 | CLAUDE.md「路徑前綴 `/api/v1/`」 | 服務間 Feign 呼叫使用 `/internal/v1/**`，Gateway 不轉發；mock-service 的 demo 操作使用 `/mock/v1/**` | 與對外 API 明確區隔，避免內部端點被外部呼叫 |

## 4. 其他技術選擇（在技術棧範圍內，供參考）

| 項目 | 選擇 |
|---|---|
| Micrometer Tracing bridge | Brave（`micrometer-tracing-bridge-brave`），只做 context 傳遞與 log 關聯；不強制接 Zipkin |
| RocketMQ Testcontainers | 沒有官方模組，以 `GenericContainer` 啟動 namesrv＋broker（同一個網路），封裝在共用的測試基底類別 |
| 通道全叢集限流 | Redisson `RRateLimiter`（Redisson 已在技術棧中） |
| Feign 熔斷 | Spring Cloud CircuitBreaker（Resilience4j） |
| 本機 K8s | kind（PRD Q9 已確認） |

## 5. 審閱重點建議

1. 第 3 節 C1–C9 的釐清是否同意。
2. ADR-0006 新增依賴是否同意。
3. [01-architecture §3.2](01-architecture.md#32-參與搶券抽獎) 參與流程與 [ADR-0002](../adr/0002-participation-with-transactional-message.md)：這是防超賣的核心設計。
4. [02-erd](02-erd.md) 的唯一索引是否涵蓋所有冪等需求。
