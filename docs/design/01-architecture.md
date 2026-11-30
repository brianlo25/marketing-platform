# 01 系統架構設計

| 項目 | 內容 |
|---|---|
| 對應 PRD | v1.1 |
| 狀態 | 已確認（2026-11-27） |
| 相關文件 | [02-erd](02-erd.md)、[03-api](03-api.md)、[04-mq](04-mq.md)、[05-redis-keys](05-redis-keys.md)、[06-es-index](06-es-index.md)、[ADR](../adr/) |
| 更新 | 2026-11-28：PRD v1.4 加入 Elasticsearch 讀取模型（§1、§3.5、§3.9、§4、§5、§8）；2026-11-30：PRD v1.5 簡易營運後台（§1、§6，ADR-0011） |

---

## 1. 整體架構

```mermaid
flowchart LR
    subgraph Client[用戶端／營運]
        APP[App 用戶<br/>/api/v1/app/**]
        OPS[營運後台 /console/<br/>由 Gateway 提供的靜態頁<br/>/api/v1/admin/**]
        DEMO[demo / 壓測腳本]
    end

    GW[marketing-gateway :8080<br/>路由・JWT・限流]

    subgraph Services[業務服務]
        CMP[campaign-service :8081<br/>活動・參與・發獎・券]
        AUD[audience-service :8082<br/>標籤・人群・快照]
        RCH[reach-service :8083<br/>模板・任務・頻控・派發・回執]
    end

    MOCK[mock-service :8089<br/>會員・行為事件・訂單・通道商・測試 token]

    subgraph Infra[基礎設施]
        MYSQL[(MySQL 8<br/>mkt_campaign / mkt_audience<br/>mkt_reach / mkt_mock)]
        REDIS[(Redis 7)]
        MQ[[RocketMQ 5]]
        ES[(Elasticsearch 8<br/>讀取模型<br/>mkt_user_profile / mkt_reach_record)]
    end

    APP --> GW
    OPS --> GW
    DEMO --> GW
    DEMO -.local only.-> MOCK
    GW --> CMP & AUD & RCH
    GW -.local only /mock/**.-> MOCK

    CMP -- Feign: eligibility / 人群鎖定 --> AUD
    RCH -- Feign: 快照分頁 / 人群判斷 / 鎖定 --> AUD
    RCH -- Feign: 用戶聯絡資訊 --> MOCK
    RCH -- Feign: 通道發送 --> MOCK
    AUD -- Feign: 全量同步 --> MOCK

    CMP & AUD & RCH & MOCK <--> MQ
    CMP & AUD & RCH & GW --> REDIS
    CMP & AUD & RCH & MOCK --> MYSQL
    AUD & RCH -- MQ 同步 / 查詢 --> ES
```

**原則**

1. 每個服務只存取自己的 schema（`mkt_campaign`、`mkt_audience`、`mkt_reach`、`mkt_mock`），**不跨服務讀寫資料庫**。
2. 同步呼叫（OpenFeign）只用於「查詢」或「必須立即得到結果」的操作，並一律設定 timeout＋熔斷（Resilience4j）。
3. 狀態變更的通知、大量任務一律走 RocketMQ。
4. 所有服務無狀態，可水平擴展；排程以 Redisson 分散式鎖確保多副本只執行一次。
5. Elasticsearch 是查詢與分析用的讀取模型，MySQL 才是權威來源；各服務只讀寫自己的 index，由 MQ 事件同步，可從 MySQL 全量重建（[06-es-index](06-es-index.md)、ADR-0008）。

### 1.1 服務職責

| 服務 | 職責 | 擁有的資料 | 依賴 |
|---|---|---|---|
| marketing-gateway | 路由、JWT 驗證（admin／app 分開）、依 IP／用戶限流、注入身分 header、阻擋 `/internal/**` | 無（Redis 限流計數） | Redis |
| campaign-service | 活動 CRUD、狀態機、審核、預熱、參與（Lua 扣減）、落庫、發獎、對帳、黑名單、券包、核銷、到期掃描 | `mkt_campaign` | audience（eligibility、人群鎖定） |
| audience-service | 標籤定義、用戶屬性副本（事件＋全量同步）、行為日聚合、規則樹、版本、快照、動態判斷、人群引用、參與門檻判斷 | `mkt_audience`、ES `mkt_user_profile` | mock（全量同步） |
| reach-service | 模板、觸達任務、執行批次與分片、頻控、勿擾、去重、通道限流與重試、回執、站內信、轉換歸因、全域設定 | `mkt_reach`、ES `mkt_reach_record` | audience（快照、判斷）、mock（聯絡資訊、通道） |
| mock-service | 會員資料產生與查詢、行為事件產生、訂單付款模擬、4 個通道商模擬（延遲／失敗率／QPS）、開發用 JWT 簽發 | `mkt_mock` | 無 |

### 1.2 Maven 模組與依賴

```mermaid
flowchart BT
    COMMON[marketing-common]
    API[marketing-api]
    GW[marketing-gateway]
    CMP[campaign-service]
    AUD[audience-service]
    RCH[reach-service]
    MOCK[mock-service]
    API --> COMMON
    CMP --> API
    AUD --> API
    RCH --> API
    MOCK --> API
    GW --> COMMON
```

| 模組 | 內容 |
|---|---|
| `marketing-common` | `ApiResponse`、`ErrorCode`／`BizException`、全域例外處理（servlet 版）、Snowflake ID 產生器與 worker ID 租約、`BusinessClock`（Asia/Taipei 業務日）、traceId 工具、個資遮罩、身分 header 解析與 `@RequireRole`、MQ 支援（訊息信封 `MqEnvelope`、冪等消費基底類別、應用層 DLQ、Outbox writer／relay）、管理端稽核（`audit_log` 寫入與查詢 API）、管理端建立類 API 冪等（`AdminIdempotency`）、排程鎖（`JobLock`，Redisson）、分頁物件。MQ／MyBatis／Redisson 相關以 auto-configuration 提供，依 classpath 與 `mkt.outbox.enabled`、`mkt.audit.enabled` 條件啟用；common 的 mapper XML 放在 `mapper/common/`，直接註冊到 MyBatis Configuration，不影響服務自己的 `@Mapper` 掃描 |
| `marketing-api` | 各服務對內 Feign client 介面（`/internal/v1/**`）、跨服務 DTO（record）、MQ 訊息 payload（record）、Topic／Tag／Consumer Group 常數 |
| 各服務 | 依第 2 節分層 |

> gateway 是 WebFlux，不引入 common 中 servlet 相關的自動設定（以條件註解區隔）。
>
> **Redisson**：只引入 `org.redisson:redisson` 用戶端（不用 `redisson-spring-boot-starter`），由 common 依 Spring Boot 的 `RedisConnectionDetails` 建立 `RedissonClient`。Spring Data Redis 維持 Lettuce，Testcontainers 的 service connection 也同時適用於兩者。

---

## 2. 服務內部分層

```
com.example.marketing.<service>
├── interfaces/
│   ├── web/admin/        # 管理端 controller
│   ├── web/app/          # 用戶端 controller
│   ├── web/internal/     # /internal/v1/** 給其他服務的 Feign 端點
│   ├── mq/               # RocketMQ listener（只做反序列化與轉呼叫 application）
│   └── dto/              # request / response record
├── application/          # 應用服務：流程編排、@Transactional、排程 job 入口
├── domain/               # 領域模型、狀態機、策略介面、規則（純 Java）
└── infrastructure/
    ├── persistence/      # MyBatis mapper 介面與 PO，XML 在 resources/mapper/
    ├── redis/            # RedisKeys、Lua 腳本封裝、Redisson
    ├── mq/               # producer、Outbox 寫入
    ├── remote/           # Feign client 的 adapter（實作 domain 定義的 port）
    └── config/
```

- 依賴方向：`interfaces → application → domain ← infrastructure`。
- domain 透過 port 介面（例：`StockGateway`、`EligibilityChecker`、`ChannelSender`）表達需要的外部能力，由 infrastructure 實作。
- `@Transactional` 只出現在 application 層；交易內不呼叫 Feign，也不直接發 MQ（改寫 Outbox，見 [ADR-0001](../adr/0001-outbox-for-db-change-events.md)）。

---

## 3. 關鍵流程

### 3.1 活動生命週期

```mermaid
sequenceDiagram
    autonumber
    actor OP as 營運
    actor AP as 審核主管
    participant C as campaign-service
    participant A as audience-service
    participant R as Redis
    participant MQ as RocketMQ

    OP->>C: POST /admin/campaigns（草稿）
    OP->>C: POST /admin/campaigns/{id}/submit
    C->>A: POST /internal/v1/audiences/{aid}/references（鎖定版本或快照，交易外）
    C->>C: TX: 驗證 → DRAFT→PENDING_REVIEW、寫狀態歷程
    AP->>C: POST /admin/campaigns/{id}/approve
    C->>C: TX: PENDING_REVIEW→PUBLISHED、Outbox(STATUS_CHANGED)
    C->>R: 交易提交後預熱：meta / stock / budget
    Note over C: 排程每分鐘（Redisson 鎖）
    C->>R: 開始前 10 分鐘：檢查預熱，缺漏則重建
    C->>C: now ≥ startAt 且預熱成功 → RUNNING（樂觀鎖條件更新）
    C->>R: 同步 meta.status
    C-->>MQ: Outbox relay → MKT_CAMPAIGN_STATUS_CHANGED
    C->>C: now ≥ endAt → ENDED，觸發最後一次對帳
```

- 狀態轉換由 domain 的 `CampaignStateMachine` 定義（純 Java，單元測試覆蓋所有合法／非法轉換）。
- 交易邊界以 `TransactionTemplate` 明確界定：人群鎖定（Feign）在交易前、預熱與 Redis 狀態同步在提交後；交易內一起寫入 `campaign`、`campaign_status_log`、`outbox_message`、`audit_log`。
- 狀態變更 API 天然冪等：活動已在該動作的目標狀態、且最後一筆歷程就是同一動作時，直接回傳目前狀態。
- **人群鎖定**（M3）：`FeignAudienceReferenceAdapter` 呼叫 `POST /internal/v1/audiences/{id}/references`（timeout 1s／2s、熔斷 `audience-reference`）。audience 回 4xx（人群不存在、停用、STATIC 沒有完成的快照）→ `10004`，不計入熔斷失敗；連線失敗、逾時、5xx → `10010`（503）。活動結束、下線、草稿刪除時釋放（盡力而為，失敗只記 log）。
- DB 更新使用 `WHERE id=? AND status=? AND version=?`，避免多副本或併發操作重複轉換。
- Redis 的 `meta.status` 在交易提交後更新；排程每分鐘再以 DB 為準同步一次，作為補償（例：下線後 Redis 更新失敗）。

### 3.2 參與（搶券／抽獎）

設計重點：**Redis 扣減成功 ⇔ MQ 訊息一定送出**。採用 RocketMQ 交易訊息，把 Lua 扣減當作「本地交易」，見 [ADR-0002](../adr/0002-participation-with-transactional-message.md)。

```mermaid
sequenceDiagram
    autonumber
    actor U as 用戶
    participant G as gateway
    participant C as campaign-service
    participant R as Redis
    participant A as audience-service
    participant MQ as RocketMQ

    U->>G: POST /app/campaigns/{id}/participations<br/>Idempotency-Key
    G->>G: JWT（app）、IP 限流、注入 X-User-Id
    G->>C: 轉發
    C->>R: SET idem NX = PROCESSING（已存在：回傳結果或「處理中」）
    C->>R: HGETALL meta（狀態、時間、門檻、限額）
    C->>R: 黑名單 ZSCORE（USER／IP／DEVICE）、用戶級限流 INCR
    opt 活動有會員等級／新客／人群門檻
        C->>A: POST /internal/v1/eligibility/check（timeout 300ms＋熔斷，失敗 fail-closed）
    end
    opt 互斥群組
        C->>R: SET mutex NX（保留）
    end
    C->>R: 預檢：庫存 > 0（領券）、用戶總次數 < 上限
    C->>C: 抽獎：服務端隨機決定 prizeId 或 MISS
    C->>MQ: 送出 half message（MKT_CAMPAIGN_PARTICIPATED）
    MQ-->>C: half 寫入成功
    C->>R: 本地交易 = Lua 原子扣減（限額＋庫存＋預算＋流水）
    alt Lua 成功
        C->>MQ: COMMIT
        C->>R: idem = 結果（TTL 24h）；MISS 時釋放 mutex 保留
        C-->>U: 200 WIN／MISS
    else Lua 拒絕（已搶完、超過限額…）
        C->>MQ: ROLLBACK
        C->>R: idem = 拒絕結果；釋放 mutex 保留
        C-->>U: 409 + 錯誤碼
    end
    Note over MQ,C: COMMIT 遺失時 broker 回查：<br/>HEXISTS journal participationId → COMMIT／ROLLBACK
```

> **實作補充（M2）**：half message 在 Lua 之前送出，所以訊息只帶「參與請求」（含抽出的候選獎品）；`seq`、實際獎品（抽獎可能因庫存或預算不足降為 MISS）與成本由 Lua 原子地寫進流水，落庫消費端以流水為準，詳見 ADR-0002 的實作補充。

**Lua 腳本**（`participate.lua`，所有 key 使用 `{campaignId}` hash tag 落在同一個 slot）

```
輸入：KEYS = meta, stock(prizeId), budget, user-total, user-daily, journal, journal-idx
     ARGV = userId, nowMillis, participationId, prizeId(0=MISS), costCents, bizDate, dailyTtl, payload
1. 狀態：meta.status ∈ {RUNNING} 或 (PUBLISHED 且 now ≥ startAt)，且 startAt ≤ now < endAt；否則 NOT_ACTIVE
2. 總限額：HGET user-total userId ≥ limitTotal → TOTAL_LIMIT
3. 每日限額：limitDaily > 0 且 HGET user-daily userId ≥ limitDaily → DAILY_LIMIT
4. 若 prizeId > 0：
     stock ≤ 0               → 領券：SOLD_OUT；抽獎：prizeId = 0（視為未中獎）
     預算存在且 budget < cost → 領券：BUDGET_EXHAUSTED；抽獎：prizeId = 0
5. 扣減：prizeId > 0 時 DECR stock、DECRBY budget cost
        seq = HINCRBY user-total userId 1；HINCRBY user-daily userId 1；EXPIRE user-daily dailyTtl
        HSET journal participationId payload(seq, prizeId, cost, ts)；ZADD journal-idx now participationId
6. 回傳 {OK, seq, prizeId}
```

- 金額在 Redis 以「分」（整數）儲存，避免 Lua 浮點誤差。
- 被拒絕的請求不扣任何計數（PRD 6.4.5）。
- 冪等 key 的處理：最終的業務結果（WIN、MISS、確定性的拒絕）會保存 24 小時；暫時性錯誤（限流、系統忙碌、依賴服務不可用）會刪除 key，讓客戶端可用同一個 key 重試。

### 3.3 落庫與發獎

```mermaid
sequenceDiagram
    autonumber
    participant MQ as RocketMQ
    participant P as campaign: GID_CAMPAIGN_PERSIST
    participant W as campaign: GID_CAMPAIGN_REWARD
    participant DB as mkt_campaign
    participant R as Redis

    MQ->>P: MKT_CAMPAIGN_PARTICIPATED
    P->>DB: TX: INSERT participation（uk_campaign_user_seq、uk_user_idem）<br/>WIN 時 INSERT outbox(MKT_REWARD_GRANT)
    P->>R: 提交後 HDEL journal / ZREM journal-idx（best effort）
    P-->>MQ: Outbox relay 立即送出 MKT_REWARD_GRANT
    MQ->>W: MKT_REWARD_GRANT
    W->>DB: TX: INSERT user_coupon（uk_participation_prize）<br/>UPDATE participation.grant_status = GRANTED
```

- 重複投遞：相同 `participationId` 的插入因主鍵或唯一鍵衝突被視為「已處理」，直接 ACK。
- 若 `uk_user_idem` 衝突但 `participationId` 不同（Redis 冪等 key 遺失導致重複扣減），不寫入，留給對帳回補 Redis（見 3.4）。
- 不在每次參與時更新 `campaign_prize.issued_count`（熱點列），改由對帳任務彙總回寫。
- 發獎失敗由 RocketMQ 重試（最多 5 次），之後進應用層 DLQ（[ADR-0005](../adr/0005-application-level-dlq.md)），可人工重送。

### 3.4 對帳（每 5 分鐘＋活動結束時）

```mermaid
flowchart TD
    S[取得 Redisson 鎖<br/>mkt:campaign:lock:reconcile] --> L[列出 RUNNING 與 1 小時內結束的活動]
    L --> J[讀取 journal-idx 中 score < now-2min 的 participationId，每批 500]
    J --> Q{DB 是否有該參與記錄}
    Q -- 有 --> D[HDEL / ZREM 流水]
    Q -- 沒有 --> W[補寫 participation（source=RECONCILE）<br/>＋ Outbox 發獎]
    W -- 唯一鍵衝突 --> RV[Lua 回補 Redis：庫存、預算、用戶計數<br/>刪除流水，記錄為少賣]
    W -- 成功 --> D
    D --> C[比對計數：Redis 已發 = 庫存總數 - 剩餘<br/>DB 已發 + 未確認流水]
    C --> F{差異方向}
    F -- Redis 已發 < 預期<br/>（Redis 遺失寫入） --> FIX[以 DB 修正 Redis：減少剩餘庫存／預算<br/>補回用戶計數]
    F -- Redis 已發 > 預期 --> REP[不增加可發數量，只記錄少賣]
    FIX --> RPT[寫入 reconcile_report、更新 campaign_prize.issued_count、輸出指標]
    REP --> RPT
```

- 修正方向**一律不讓可發數量增加**（PRD 6.4.8）。
- 若 `meta` key 不存在（Redis 重啟或資料遺失），先依 DB 完整重建預熱資料：剩餘庫存 = 總庫存 - DB 已發；用戶計數由 DB 彙總載入。重建期間參與 API 回傳 `CAMPAIGN_NOT_ACTIVE`（預熱未完成），不冒超賣風險。
- 每人次數只比對「上一次對帳水位之後有參與的用戶」，避免每次全量比對。

### 3.5 人群快照計算

```mermaid
sequenceDiagram
    autonumber
    actor OP as 營運／reach-service
    participant A as audience-service
    participant DB as mkt_audience
    participant ES as Elasticsearch

    OP->>A: 建立快照（audienceId, version）
    A->>DB: INSERT audience_snapshot(PENDING)
    Note over A: 排程每 5 秒掃描 PENDING（Redisson 鎖 per snapshot）
    A->>DB: PENDING → RUNNING
    A->>ES: 規則樹 → 候選查詢（ADR-0009），開啟 PIT
    loop search_after 依 userId 分頁，每頁 1,000 個候選
        A->>ES: 下一頁候選 userId
        A->>DB: 讀取候選的 user_profile、user_tag_value、user_behavior_daily
        A->>A: RuleEvaluator 逐人判斷（與動態判斷同一份程式）
        A->>DB: 批次 INSERT audience_snapshot_member（每批 500）、更新進度與心跳
    end
    A->>DB: RUNNING → COMPLETED（total_count）
```

- 規則判斷在記憶體中執行，靜態快照與動態判斷共用 domain 的 `RuleEvaluator`，見 [ADR-0007](../adr/0007-audience-rule-evaluation-in-memory.md)。
- ES 只提供候選（一定包含所有符合者），成員資格仍以 MySQL 資料判斷，所以結果與動態判斷一致（[ADR-0009](../adr/0009-rule-tree-to-es-candidate-query.md)）；ES 查詢失敗時清除已寫入的成員，改以 user_id 游標分頁全量掃描 MySQL 重算。
- `RUNNING` 超過 5 分鐘沒有心跳視為中斷，重置為 `PENDING`，重新計算前先刪除該快照已寫入的成員。
- 多副本：重置過期快照在 `snapshot-scan-job` 鎖內執行；計算時先取得該快照的鎖再以條件更新 PENDING → RUNNING，所以同一快照不會被同時計算，不同快照可由不同副本並行。
- 成員總數超過上限（`mkt.audience.snapshot.max-size`，預設 200 萬）時清除已寫入的成員並標記 `FAILED`。
- 實測（整合測試，Testcontainers MySQL）：2 萬人規則含屬性、自訂標籤與兩個行為條件，約 2 秒完成。
- 完成後 30 天由每小時的清除排程刪除（被引用的快照保留）。

### 3.6 定時批量觸達

```mermaid
sequenceDiagram
    autonumber
    participant S as reach 排程（每 10 秒，Redisson 鎖）
    participant A as audience-service
    participant DB as mkt_reach
    participant MQ as RocketMQ
    participant D as reach: GID_REACH_DISPATCH
    participant R as Redis
    participant M as mock 通道

    S->>DB: 找出 SCHEDULED 且 scheduleAt ≤ now 的任務
    S->>DB: TX: INSERT reach_execution（uk_task_id）PREPARING、任務 → RUNNING
    alt DYNAMIC 人群
        S->>A: POST /internal/v1/snapshots（鎖定版本，一次性快照）
        S->>A: 輪詢快照狀態直到 COMPLETED
    end
    loop 快照成員游標分頁，每頁 500 人
        S->>A: GET /internal/v1/snapshots/{sid}/members?cursor
        S->>DB: TX: INSERT reach_shard、Outbox(MKT_REACH_DISPATCH:SHARD)、更新 dispatch_cursor
    end
    MQ->>D: SHARD（executionId, shardNo, userIds[≤500]）
    D->>M: POST /internal/v1/users/contacts（批次取聯絡資訊）
    D->>DB: 批次 INSERT IGNORE reach_message（uk_dedup_key）
    loop 該片每一則 PENDING 訊息（PRD 6.15 順序）
        D->>D: 有效期 → 退訂 → 聯絡資訊 → 模板變數
        D->>D: 勿擾時段？DEFER：DEFERRED＋定時訊息；SKIP：SKIPPED
        D->>R: 頻控 Lua（原子檢查＋計數）
        D->>R: 通道限流（Redisson RRateLimiter）
        D->>M: POST /internal/v1/channels/{ch}/send（timeout 3s、熔斷）
        D->>DB: 更新狀態 SENT／重試／FAILED（FAILED 回補頻控）
    end
    D->>DB: shard → DONE；execution.shard_done + 1；全部完成 → COMPLETED
```

- **分片與 MQ 訊息的一致性**：分片記錄與 `MKT_REACH_DISPATCH` 透過 Outbox 在同一交易寫入。
- **崩潰恢復**：派發中斷時，下一輪排程從 `dispatch_cursor` 繼續；分片消費中斷時，MQ 重新投遞，已非 `PENDING` 的訊息直接略過。
- **去重**：`reach_message.dedup_key = B:{executionId}:{userId}` 唯一索引，MQ 重複投遞或 DLQ 重送都不會重複建立；送出前以條件更新「認領」該則訊息（`next_retry_at` 設為 60 秒租約，只有一個消費端成功），所以同一分片被多個消費端同時處理也只會呼叫通道一次。批次插入依 dedup key 排序，死鎖時重試。
- **IN_APP 站內信** 是平台內部通道：寫入訊息即為送達（狀態直接到 `DELIVERED`），不呼叫 mock 通道，這樣 10 萬人可以在 5 分鐘內完成。
- **重試**：可重試的錯誤透過 `MKT_REACH_DELAYED`（tag `SEND_RETRY`）定時訊息，間隔 1s、4s、16s，不阻塞分片；熔斷開啟時延後 30 秒重試，不增加重試次數。重試時 `freq_counted=1`，不重複計入頻控。
- **暫停／取消（P1）**：消費端在處理每一片前、以及每 50 則訊息檢查任務狀態。暫停時把分片標為 `SUSPENDED` 並 ACK，恢復時由排程重新送出這些分片；取消時，尚未處理的分片直接 ACK、不建立訊息；已建立但還沒送出的訊息（`PENDING`、`DEFERRED`）標為 `SKIPPED(TASK_CANCELLED)`（新增的跳過原因，見 [README](README.md#3-對-prd-的釐清待確認) C6）。

### 3.7 事件觸發觸達（加購未結帳）

```mermaid
sequenceDiagram
    autonumber
    participant MOCK as mock-service
    participant MQ as RocketMQ
    participant T as reach: GID_REACH_USER_EVENT
    participant R as Redis
    participant DL as reach: GID_REACH_DELAYED
    participant A as audience-service

    MOCK->>MQ: MKT_USER_EVENT:CART_ADD（t0）
    MQ->>T: CART_ADD
    T->>T: 找出 ACTIVE 的 CART_ABANDONED 任務（本地快取 30 秒）
    T->>R: SET cart-pending:{task}:{user} NX（已有等待中的檢查則略過）
    T->>MQ: MKT_REACH_DELAYED:CART_CHECK，deliverTime = t0 + N 分鐘
    MOCK->>MQ: MKT_USER_EVENT:ORDER_PAID
    MQ->>T: ORDER_PAID → SET last-paid:{user} = paidAt（TTL 25h）
    MQ->>DL: CART_CHECK（到期）
    DL->>R: GET last-paid > t0？→ 不發送；DEL cart-pending
    DL->>R: SET cooldown:{task}:{user} NX EX cooldown
    opt 任務設定人群過濾
        DL->>A: POST /internal/v1/audiences/match（啟用時鎖定的版本）
    end
    DL->>DL: 建立 reach_message（dedup_key = E:{task}:{user}:{t0 分鐘}）→ 走 3.6 的單人發送流程
```

- `COUPON_EXPIRING`：消費 `MKT_COUPON_EXPIRING`，`dedup_key = E:{taskId}:{userCouponId}`；冷卻期同樣適用。
- 定時訊息（勿擾延後、重試、加購檢查）統一使用 RocketMQ 5 定時訊息；批量任務排程則用「任務表＋排程掃描」，理由見 [ADR-0003](../adr/0003-scheduling-task-table-and-timer-message.md)。

### 3.8 回執與轉換歸因

```mermaid
sequenceDiagram
    autonumber
    actor U as 用戶
    participant M as mock 通道
    participant RC as reach（app API）
    participant MQ as RocketMQ
    participant RR as reach: GID_REACH_RECEIPT
    participant CV as reach: GID_REACH_USER_EVENT／GID_REACH_PARTICIPATION
    participant DB as mkt_reach

    M-->>MQ: 受理後 0–5 秒：MKT_REACH_RECEIPT DELIVERED／DELIVERY_FAILED
    U->>RC: POST /app/reach/messages/{id}/open、/click
    RC->>RC: 檢查訊息屬於該用戶
    RC-->>MQ: MKT_REACH_RECEIPT OPENED／CLICKED
    MQ->>RR: 回執
    RR->>DB: 狀態只能前進：UPDATE ... WHERE id=? AND status_rank < ?<br/>同時補齊前面的時間欄位
    MQ->>CV: MKT_USER_EVENT:ORDER_PAID 或 MKT_CAMPAIGN_PARTICIPATED
    CV->>DB: 在 72 小時內找該用戶「已點擊、且任務轉換目標相符」的最近一則訊息
    CV->>DB: TX: INSERT reach_conversion（uk_type_ref）、UPDATE message.converted = 1
```

- 回執的冪等：狀態前進的條件更新本身就是冪等的，重複或亂序的回執都不會讓狀態倒退。
- 歸因的相符條件：任務轉換目標為 `ORDER_PAID` 時，任何付款訂單都相符；目標為 `CAMPAIGN_PARTICIPATION` 時，只有參與「任務關聯的活動」才相符（對 PRD 6.17 的釐清，見 [README](README.md#3-對-prd-的釐清待確認)）。

### 3.9 Elasticsearch 同步與重建

```mermaid
sequenceDiagram
    autonumber
    participant S as audience／reach（業務交易）
    participant DB as MySQL
    participant MQ as RocketMQ
    participant C as GID_AUDIENCE_ES_SYNC／GID_REACH_ES_SYNC
    participant ES as Elasticsearch

    S->>DB: TX: 寫入用戶屬性／行為／標籤／訊息狀態 + outbox(MKT_*_CHANGED {ids})
    DB-->>MQ: Outbox relay
    MQ->>C: ids（≤ 500）
    C->>DB: 批次讀取目前狀態（readAt）
    C->>ES: bulk index（_id＝業務 ID，version＝readAt，external_gte）→ 別名的 index＋重建中的 index
```

- 事件只帶 ID，消費端讀 MySQL 的最新狀態；重複或亂序的事件不會讓 ES 倒退（[ADR-0008](../adr/0008-elasticsearch-read-model-sync.md)）。
- 重建（`ADMIN` 管理 API）：建立新 index＋`_rebuild` 別名 → 從 MySQL 依主鍵分頁 bulk 寫入 → 原子切換別名；期間的同步寫入同時寫新舊 index，查詢不中斷（[06-es-index §0.5](06-es-index.md#05-重建aud-016rch-029)）。
- 啟動時 `EsIndexManager` 檢查並建立 index 與別名；mapping 版本升級時建新版 index、`_reindex`、切換別名。

---

## 4. 一致性設計總覽

| 場景 | 機制 | 文件 |
|---|---|---|
| Redis 扣減 → 參與事件 | RocketMQ 交易訊息（Lua 為本地交易，回查 journal） | ADR-0002 |
| DB 變更 → 事件（狀態變更、發獎、到期、分片派發、核銷） | Outbox 表＋relay（提交後立即送出＋每秒掃描補送） | ADR-0001 |
| MQ 消費冪等 | 優先用業務唯一鍵；沒有業務鍵時用 `mq_consume_record` | [04-mq](04-mq.md#5-消費冪等) |
| 參與落庫 | `uk_campaign_user_seq`、`uk_user_idem` | [02-erd](02-erd.md) |
| 發獎 | `uk_participation_prize` | 同上 |
| 觸達去重 | `uk_dedup_key` | 同上 |
| 回執 | 狀態只能前進的條件更新 | 同上 |
| 轉換 | `uk_type_ref`（一個轉換事件只歸因一次） | 同上 |
| 排程多副本 | Redisson 鎖＋狀態條件更新（樂觀鎖）＋唯一鍵（例：`uk_task_id`） | — |
| Redis 與 DB 差異 | 對帳任務 | 3.4 |
| MySQL → Elasticsearch | Outbox 通知＋消費端回讀 MySQL＋external version；可全量重建 | ADR-0008、3.9 |

---

## 5. 韌性與降級

| 依賴 | timeout | 熔斷（Resilience4j） | 失敗時的行為 |
|---|---|---|---|
| campaign → audience eligibility | 連線 200ms／讀取 300ms | 10 秒視窗內失敗率 50% 開啟，30 秒半開 | 有人群／等級／新客門檻的活動拒絕參與（`11014`，fail-closed）；無門檻活動不受影響 |
| campaign → audience 人群鎖定 | 1s／2s | 同上 | 提交審核失敗，回傳 503，可重試 |
| reach → audience 快照分頁 | 1s／3s | 同上 | 派發暫停，下一輪排程從游標繼續 |
| reach → audience 人群判斷 | 200ms／300ms | 同上 | 拋出例外 → MQ 重試 |
| reach → mock 聯絡資訊 | 500ms／2s | 同上 | 拋出例外 → 分片重新投遞 |
| reach → mock 通道 | 500ms／3s | 每個通道一個熔斷器 | 可重試錯誤退避重試；熔斷時延後 30 秒，不記為失敗 |
| Redis（頻控） | 指令 timeout 500ms | — | 拋出例外 → 訊息留在 `PENDING`，分片重試（fail-closed，PRD 7.2） |
| Elasticsearch | 連線 1s／socket 5s | — | 快照改用 MySQL 全量掃描、預估改用 MySQL 抽樣、明細與彙總改查 MySQL；同步事件拋出例外交給 MQ 重試（PRD 6.20 規則 9） |

- Feign 統一使用 `marketing-api` 中的 client 介面；呼叫方在 infrastructure 層包一層 adapter 加上 `@CircuitBreaker`，並把遠端錯誤轉成 domain 例外。
- 優雅關機：`server.shutdown=graceful`（30 秒），RocketMQ consumer 先 shutdown 再關閉 Spring context；K8s `preStop` sleep 5 秒，讓 endpoint 先摘除。

---

## 6. 安全

1. **兩組 JWT**：管理端（issuer `mkt-admin`）與用戶端（issuer `mkt-app`）使用不同的 HS256 金鑰，由環境變數 `MKT_JWT_ADMIN_SECRET`、`MKT_JWT_APP_SECRET` 注入（K8s Secret）。實作方式見 [ADR-0006](../adr/0006-jwt-with-spring-security-oauth2-jose.md)。
2. Gateway 驗證通過後**移除**客戶端自帶的身分 header，再注入：

   | Header | 來源 | 說明 |
   |---|---|---|
   | `X-User-Id` | app token `sub` | 用戶 ID |
   | `X-Device-Id` | app token `did`（選填）或請求 header | 黑名單裝置檢查 |
   | `X-Admin-Id` | admin token `sub` | 管理端操作者 |
   | `X-Admin-Role` | admin token `role` | `OPERATOR`／`APPROVER`／`ADMIN` |
   | `X-Client-Ip` | 連線來源（信任 K8s ingress 的 `X-Forwarded-For` 第一段） | IP 黑名單 |

3. 角色授權在服務內以 `@RequireRole(Role.APPROVER)` 宣告（common 提供的 interceptor），包含關係 `ADMIN ⊇ APPROVER ⊇ OPERATOR`。
4. `/internal/v1/**` 不經 Gateway 對外；Gateway 對此前綴一律回 404。K8s Service 為 ClusterIP。
5. 個資遮罩：common 提供 `MaskUtils`（手機 `0912***678`、Email `a***@example.com`）；Logback 只輸出遮罩後的值，管理端訊息明細也回傳遮罩值。
6. MyBatis 只用 `#{}`；排序欄位等無法參數化的地方使用白名單 enum 轉換，不接受原始字串。
7. **營運後台**（PLT-014、[ADR-0011](../adr/0011-operations-console-served-by-gateway.md)）：`/console/**` 是 Gateway 的靜態資源，頁面不需要 token，但它呼叫的 API 與其他客戶端一樣經過鑑權、限流與服務端角色檢查。`ConsoleFilter` 加上 CSP（`script-src 'self'`、不允許 inline script／eval、`frame-ancestors 'none'`）、`nosniff`、`X-Frame-Options: DENY`；頁面只用 `textContent` 輸出資料；token 存在 `sessionStorage`。`MKT_GATEWAY_CONSOLE_ENABLED=false` 時回 404。

---

## 7. 可觀測性

| 類別 | 做法 |
|---|---|
| 指標 | Micrometer → `/actuator/prometheus`。自訂指標見下表 |
| Tracing | Micrometer Tracing（Brave bridge，只做 context 傳遞與 log 關聯，不強制接 exporter）；HTTP 使用 W3C `traceparent`；MQ 由 common 的 producer／consumer 包裝在訊息 user property 中帶 `traceparent` 並在消費端還原 |
| traceId 回應 | `ApiResponse.traceId` 取目前 span 的 traceId |
| Log | Spring Boot 預設 pattern，每行帶 `[服務名] [thread] [traceId spanId]`（MDC）；不引入 JSON encoder（[ADR-0010](../adr/0010-container-images-and-kubernetes-layout.md)） |
| 驗證 | 整合測試確認同一個 traceId 從 Gateway 轉送到服務（`traceparent`）、出現在服務的 `ApiResponse.traceId` 與送出的 MQ 訊息，並由消費端延續到它寫出的下一個事件 |

**自訂指標（主要）**

| 名稱 | 型別 | 標籤 |
|---|---|---|
| `mkt_participation_total` | counter | `campaign`, `play_type`, `result`（WIN／MISS／錯誤碼） |
| `mkt_participation_seconds` | timer | `play_type` |
| `mkt_stock_remaining` | gauge | `campaign`, `prize` |
| `mkt_reconcile_diff_total` | counter | `campaign`, `type`（JOURNAL_REPAIRED／REVERTED／COUNT_FIXED） |
| `mkt_reward_grant_seconds` | timer | — （參與時間到入券包） |
| `mkt_preheat_failed_total` | counter | `campaign` |
| `mkt_audience_match_seconds` | timer | `mode`（DYNAMIC／SNAPSHOT） |
| `mkt_snapshot_build_seconds` | timer | — |
| `mkt_reach_message_total` | counter | `channel`, `status`, `reason` |
| `mkt_channel_call_seconds` | timer | `channel`, `outcome` |
| `mkt_freq_capped_total` | counter | `channel`, `scope`（GLOBAL／CHANNEL） |
| `mkt_dispatch_phase_seconds` | timer | `phase`（prepare／build／insert／send／finish）：每個分片各階段耗時 |
| `mkt_gateway_auth_rejected_total`、`mkt_gateway_rate_limited_total` | counter | `kind`／`rule` |
| `mkt_outbox_pending` | gauge | `service` |
| `mkt_mq_consume_seconds` | timer | `group`, `outcome` |
| `mkt_dlq_messages_total` | counter | `group` |
| `mkt_es_sync_seconds` | timer | `index`, `outcome`（ok／conflict／error） |
| `mkt_es_rebuild_documents_total` | counter | `index` |
| `mkt_es_fallback_total` | counter | `index`, `operation`（snapshot／estimate／search／summary） |

---

## 8. 部署架構（K8s，M7 定案：[ADR-0010](../adr/0010-container-images-and-kubernetes-layout.md)）

```
namespace: marketing
├── marketing-gateway   Deployment(2) + Service(ClusterIP) + Ingress(local: NodePort)
├── campaign-service    Deployment(2) + Service + HPA(CPU 70%, 2–6)
├── audience-service    Deployment(2) + Service + HPA
├── reach-service       Deployment(2) + Service + HPA
├── mock-service        Deployment(1) + Service          ← 只在 local overlay
├── ConfigMap           每個服務一份（Spring Cloud Kubernetes Config 讀取）
├── Secret              DB／Redis 密碼、JWT 金鑰
├── ServiceAccount+Role 讀取 services/endpoints/configmaps（Spring Cloud Kubernetes 需要）
└── 中介軟體            local overlay：MySQL、Redis、RocketMQ（namesrv＋broker）、Elasticsearch（單節點）StatefulSet
                       prod overlay：假設使用外部託管服務，只提供連線設定
```

- **服務發現**：K8s 環境使用 Spring Cloud Kubernetes Discovery＋Spring Cloud LoadBalancer，Feign 以服務名稱呼叫（`audience-service`）；本機非 K8s 環境以 `spring.cloud.discovery.client.simple.instances` 指向 `localhost:<port>`。叢集內 `MKT_*_URL` 設為 Service DNS，避免 Gateway 的 reactive discovery 合併到 `localhost`（ADR-0010）。
- **檔案結構**：`deploy/k8s/base`（namespace、RBAC、`platform-config`、gateway／campaign／audience／reach 的 Deployment＋Service＋HPA＋ConfigMap）、`overlays/local`（mock-service、MySQL／Redis／RocketMQ／ES 單節點、topic 建立 Job、NodePort 30080、`secretGenerator` 讀取 git 忽略的 `secrets.env`）、`overlays/prod`（外部中介軟體位址、Ingress、映像 registry、Secret 由部署流程建立）。MySQL 與 RocketMQ 的初始化腳本放在 `deploy/init/`，docker-compose 與 local overlay 共用。
- **容器**：非 root（UID 10001）、唯讀根目錄（`/tmp` 為 emptyDir，`user.home=/tmp` 供 RocketMQ client 寫 log）、`startupProbe` 最多 3 分鐘、rolling update `maxUnavailable: 0`。
- **設定**：`spring.config.import=optional:kubernetes:`；敏感值一律來自 Secret 轉成的環境變數。
- **Probe**：`/actuator/health/readiness`、`/actuator/health/liveness`；readiness 包含 DB、Redis；Elasticsearch 只納入 health、不納入 readiness（ES 不可用時有降級，PRD 6.20 規則 9）；RocketMQ 連線不納入 readiness（避免 MQ 短暫異常讓整個服務被摘除），改以指標告警。
- **時區**：容器 JVM 參數 `-Duser.timezone=UTC`；JDBC `connectionTimeZone=UTC`；業務日由 `BusinessClock`（`Asia/Taipei`）計算。

### 8.1 本機 docker-compose

| 元件 | 映像 | 說明 |
|---|---|---|
| MySQL | `mysql:8.0` | 初始化 script 建立 4 個 schema 與各服務帳號（只授權自己的 schema） |
| Redis | `redis:7` | 開啟 AOF（`appendfsync everysec`） |
| Elasticsearch | `docker.elastic.co/elasticsearch/elasticsearch:8.10.4` | 單節點（`discovery.type=single-node`）、本機關閉安全機制（PRD Q15）、heap 512 MB；Kibana 以 compose profile `kibana` 選擇性啟動 |
| RocketMQ | `apache/rocketmq:5.3.2` namesrv＋broker | broker 開啟 timer（`timerWheelEnable=true`）、`brokerIP1=127.0.0.1`（服務跑在 host 上）、不掛 store volume；init container 以 `mqadmin updateTopic` 建立 topic 並設定 `message.type`（NORMAL／TRANSACTION／DELAY），見 [04-mq](04-mq.md) |

- 密碼放在 `deploy/.env`（由 `deploy/.env.example` 複製，git-ignored）；compose 與服務的 `local` profile 讀同一份檔案。
- 對外 port 由 `MKT_DB_PORT`、`MKT_REDIS_PORT` 控制，本機已有 MySQL／Redis 時可改用其他 port。
- 整合測試不使用 compose，而是由 Testcontainers 啟動；MySQL 測試容器的資料目錄放在 tmpfs（在慢速磁碟的 Docker Desktop 上，啟動時間從 4 分鐘以上降到約 15 秒）。

---

## 9. 共通技術約定

| 項目 | 約定 |
|---|---|
| ID | Snowflake 64-bit（41 位毫秒時間、10 位 worker、12 位序號），epoch `2026-01-01T00:00:00Z`；worker ID 以各服務 schema 的 `id_worker_lease` 租約分配，見 [ADR-0012](../adr/0012-snowflake-worker-id-via-database-lease.md)（取代 ADR-0004 的 Redis 租約）。JSON 中一律以**字串**輸出，避免 JavaScript 精度問題 |
| 時間 | DB 使用 `DATETIME(3)` 存 UTC；API 輸入接受帶偏移的 ISO-8601，輸出統一為 `+08:00` |
| 金額 | DB `DECIMAL(18,2)`、Java `BigDecimal`、JSON number；Redis 內以「分」為整數 |
| 分頁 | 管理端列表：`page`（從 1 開始）＋`size`（≤ 100），回傳 `{items, total, page, size}`；大量資料（快照成員、站內信、訊息明細）：游標 `cursor`＋`size`，回傳 `{items, nextCursor}` |
| 樂觀鎖 | 更新類 API 的 request 帶 `version`；衝突回傳 `90006` |
| 錯誤碼 | 見 [03-api](03-api.md#6-錯誤碼) |
| 設定值 | 業務參數（頻控、勿擾、免運成本上限等）放在 DB 設定表或 ConfigMap，不寫死在程式 |
