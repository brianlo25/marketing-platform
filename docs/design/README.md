# 設計文件（Phase 1-2）

| 項目 | 內容 |
|---|---|
| 對應 PRD | [v1.4](../PRD.md) |
| 狀態 | 已確認（2026-11-27） |
| 最後更新 | 2026-11-28（加入 Elasticsearch） |

## 1. 文件索引

| 文件 | 內容 |
|---|---|
| [01-architecture.md](01-architecture.md) | 服務職責、模組依賴、分層、關鍵流程時序圖（活動、參與、發獎、對帳、快照、批量觸達、事件觸發、回執與轉換）、一致性、韌性、安全、可觀測性、部署 |
| [02-erd.md](02-erd.md) | 4 個 schema 的資料表、欄位、索引、容量估算 |
| [03-api.md](03-api.md) | 路由、header、回應與分頁格式、冪等、各服務 API、錯誤碼 |
| [04-mq.md](04-mq.md) | Topic、Tag、Consumer Group、訊息格式、消費冪等、Outbox relay、交易訊息 |
| [05-redis-keys.md](05-redis-keys.md) | Redis key、型別、TTL、Lua 腳本、記憶體估算 |
| [06-es-index.md](06-es-index.md) | Elasticsearch index：命名與別名、mapping、同步、重建、規則樹轉查詢、查詢限制 |

## 2. 架構決策（ADR）

| ADR | 決定 | 需要確認的點 |
|---|---|---|
| [0001](../adr/0001-outbox-for-db-change-events.md) | DB 變更事件一律走 Outbox 表＋relay | — |
| [0002](../adr/0002-participation-with-transactional-message.md) | 參與流程用 RocketMQ 交易訊息，Lua 扣減作為本地交易，回查扣減流水 | — |
| [0003](../adr/0003-scheduling-task-table-and-timer-message.md) | 任務級排程用「任務表＋排程掃描」；單則延遲（勿擾、重試、加購檢查）用 RocketMQ 5 定時訊息，並以掃描補償 | — |
| [0004](../adr/0004-snowflake-worker-id-via-redis-lease.md) | ~~Snowflake worker ID 由 Redis 租約分配~~（已被 0012 取代） | — |
| [0005](../adr/0005-application-level-dlq.md) | DLQ 以各服務的 `mq_dead_letter` 表實作查詢與重送，原生 `%DLQ%` 作最後防線 | — |
| [0006](../adr/0006-jwt-with-spring-security-oauth2-jose.md) | JWT 使用 Spring Security OAuth2 Resource Server／JOSE（Nimbus） | 新增依賴已獲同意 |
| [0007](../adr/0007-audience-rule-evaluation-in-memory.md) | 規則樹統一在 Java 記憶體中判斷，快照以游標分頁載入資料 | — |
| [0008](../adr/0008-elasticsearch-read-model-sync.md) | ES 讀取模型以 Outbox 通知＋消費端回讀 MySQL 同步，external version 防亂序，重建期間雙寫 | — |
| [0009](../adr/0009-rule-tree-to-es-candidate-query.md) | 規則樹轉成 ES 候選查詢（超集合），成員資格仍由 `RuleEvaluator` 以 MySQL 資料判斷 | — |
| [0010](../adr/0010-container-images-and-kubernetes-layout.md) | 映像用共用 Dockerfile；Spring Cloud Kubernetes 只在 `kubernetes` profile 啟用；Kustomize base＋local／prod overlay；log 維持 pattern 格式 | 新增 `spring-cloud-starter-kubernetes-client-all`（既定技術棧） |
| [0011](../adr/0011-operations-console-served-by-gateway.md) | 簡易營運後台為 Gateway 提供的靜態頁（原生 JavaScript），嚴格 CSP | — |
| [0012](../adr/0012-snowflake-worker-id-via-database-lease.md) | Snowflake worker ID 改以各服務 schema 的 `id_worker_lease` 租約分配（取代 0004） | prod MySQL 須提交即持久 |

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
| Elasticsearch 客戶端 | `spring-boot-starter-data-elasticsearch`（Boot 管理版本）；程式使用底層 `ElasticsearchClient`（bool query、PIT、`search_after`、bulk、alias 操作都有型別化 API） |
| ES Testcontainers | `org.testcontainers:elasticsearch`，關閉安全機制、heap 512 MB |

## 5. 審閱重點建議

1. 第 3 節 C1–C9 的釐清是否同意。
2. ADR-0006 新增依賴是否同意。
3. [01-architecture §3.2](01-architecture.md#32-參與搶券抽獎) 參與流程與 [ADR-0002](../adr/0002-participation-with-transactional-message.md)：這是防超賣的核心設計。
4. [02-erd](02-erd.md) 的唯一索引是否涵蓋所有冪等需求。

## 6. P0 功能與設計對照（自我檢查）

每個 P0 功能的設計位置；檢查方式：以腳本列出 PRD 的所有 P0 編號，確認每一個都落在下表的某個範圍內。

| 需求 | 功能 | 設計 |
|---|---|---|
| CMP-001～003、007 | 活動 CRUD、審核、下線 | [01 架構](01-architecture.md) §3.1、[02 ERD](02-erd.md) §1.1／1.3、[03 API](03-api.md) §1.1 |
| CMP-006 | 自動狀態流轉 | [01 架構](01-architecture.md) §3.1、ADR-0003、[05 Redis](05-redis-keys.md) §1（排程鎖） |
| CMP-008 | 預熱 | [01 架構](01-architecture.md) §3.1、[05 Redis](05-redis-keys.md) §1 |
| CMP-101～104 | 玩法策略、領券、抽獎、券規格 | [01 架構](01-architecture.md) §2、§3.2、[02 ERD](02-erd.md) §1.2 |
| CMP-201～205 | 門檻、限額、庫存與預算 | [01 架構](01-architecture.md) §3.2、[05 Redis](05-redis-keys.md) §1（Lua）、[03 API](03-api.md) §2.4（eligibility） |
| CMP-301～305 | 參與、原子扣減、落庫、發獎、對帳 | [01 架構](01-architecture.md) §3.2～3.4、ADR-0002、[04 MQ](04-mq.md) §7、[02 ERD](02-erd.md) §1.4～1.8 |
| CMP-306、307 | 參與記錄與券查詢 | [03 API](03-api.md) §1.1、§1.3 |
| CMP-308 | 券到期事件 | [04 MQ](04-mq.md) §2、[01 架構](01-architecture.md) §3.7 |
| CMP-401～404 | 限流、黑名單、冪等 | [05 Redis](05-redis-keys.md) §1、§4、[03 API](03-api.md) §0.5、[02 ERD](02-erd.md) §1.7 |
| AUD-001～006 | 標籤、屬性同步、行為聚合、規則樹、人群、版本 | [02 ERD](02-erd.md) §2、[03 API](03-api.md) §2.1～2.3、ADR-0007 |
| AUD-007 | 靜態快照 | [01 架構](01-architecture.md) §3.5、ADR-0009、[06 ES](06-es-index.md) §1.4 |
| AUD-008 | 動態判斷 | [03 API](03-api.md) §2.4、ADR-0007 |
| AUD-009 | 人數預估 | [03 API](03-api.md) §2.2、[06 ES](06-es-index.md) §1.4、ADR-0009 |
| AUD-014 | 用戶檔案索引 | [06 ES](06-es-index.md) §1、ADR-0008、[04 MQ](04-mq.md) §2 |
| AUD-015 | 規則樹轉 ES 查詢 | [06 ES](06-es-index.md) §1.3、ADR-0009 |
| AUD-016 | 用戶檔案索引重建 | [06 ES](06-es-index.md) §0.5、[03 API](03-api.md) §4、[02 ERD](02-erd.md) §0.2 |
| RCH-001～003 | 模板、預覽、變數來源 | [03 API](03-api.md) §3.1、[02 ERD](02-erd.md) §3.1 |
| RCH-004～009 | 定時任務、分片派發、去重、mock 通道、限流重試、回執 | [01 架構](01-architecture.md) §3.6、ADR-0003、[02 ERD](02-erd.md) §3.2～3.5、[04 MQ](04-mq.md) §2～5、[05 Redis](05-redis-keys.md) §3 |
| RCH-010、011 | 開啟點擊追蹤、任務報表 | [01 架構](01-architecture.md) §3.8、[03 API](03-api.md) §3.2、§3.4 |
| RCH-012 | DLQ | ADR-0005、[03 API](03-api.md) §4 |
| RCH-015、017～019 | 事件觸發、頻控、勿擾、轉換 | [01 架構](01-architecture.md) §3.7、§3.8、[05 Redis](05-redis-keys.md) §3、[02 ERD](02-erd.md) §3.6 |
| RCH-026、027 | 觸達明細索引與查詢 | [06 ES](06-es-index.md) §2、[03 API](03-api.md) §3.2、ADR-0008 |
| RCH-028 | 成效彙總查詢 | [06 ES](06-es-index.md) §2.3、[03 API](03-api.md) §3.2 |
| RCH-029 | 觸達明細索引重建 | [06 ES](06-es-index.md) §0.5、[03 API](03-api.md) §4 |
| PLT-001、002、007 | 統一回應、health、Flyway、OpenAPI | [03 API](03-api.md) §0.3、§6、[01 架構](01-architecture.md) §8、§9 |
| PLT-003～006 | Gateway 路由、JWT、限流、開發 token | [01 架構](01-architecture.md) §6、ADR-0006、[03 API](03-api.md) §0.1、§5、[05 Redis](05-redis-keys.md) §4 |
| PLT-008～010 | 可觀測性、K8s、壓測 | [01 架構](01-architecture.md) §7、§8（細節於 M7 定案） |
| PLT-011 | mock-service | [03 API](03-api.md) §5、[02 ERD](02-erd.md) §4 |
| PLT-012 | Demo 與 README | PRD 4.4（M8 依此撰寫腳本） |
| PLT-013 | ES 索引管理 | [06 ES](06-es-index.md) §0、ADR-0008、[05 Redis](05-redis-keys.md) §5.1 |
