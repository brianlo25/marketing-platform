# CLAUDE.md

本檔是 Claude Code 在此專案的工作指引。每次開始工作前請先完整閱讀本檔與 `docs/progress.md`。

---

## 1. 專案概述

**專案名稱**：Marketing Platform（電商行銷活動系統）

以「**活動模組**」與「**觸達**」為兩大基底，打造一套可在 Kubernetes 上運行的微服務行銷系統。

- **活動模組**：決定「給用戶什麼、用什麼規則」——活動設定、玩法、門檻、庫存與預算、參與、發獎、防刷。
- **觸達**：決定「讓誰知道、什麼時候、透過哪個通道」——人群圈選、觸達任務（定時批量／事件觸發）、模板、頻率控制、通道發送、回執與成效追蹤。

專案分兩個階段，**必須依序進行**：

1. **Phase 1 – PRD**：自行發想功能，撰寫 `docs/PRD.md`。
2. **Phase 2 – 實作**：依據 PRD，完全由 AI 實作整套服務。

---

## 2. 工作流程與關卡（Gate）

每個關卡完成後**必須停下來，等使用者確認後才能進入下一步**。

| 階段 | 產出 | 關卡 |
|---|---|---|
| Phase 1-1 | `docs/PRD.md` | 使用者審閱 PRD |
| Phase 1-2 | `docs/design/`（架構、ERD、API、MQ、Redis Key 設計） | 使用者審閱設計 |
| Phase 2 | 依 Milestone（見第 9 節）逐一實作 | 每個 Milestone 完成後直接進行下一個直到結束 |

### 通用守則
- **PRD 是需求的唯一依據**。實作時發現 PRD 不足或矛盾，先提出、更新 PRD，不要自行擴充範圍。
- 需求不明確時**先問**，不要猜。
- 重要技術決策寫成 ADR：`docs/adr/NNNN-標題.md`（背景／選項／決定／後果）。
- 每次工作結束前更新 `docs/progress.md`：已完成、進行中、下一步、已知問題。
- 每次和 AI 協作的重點（關鍵指令、決策、修正）簡要記錄在 `docs/ai-log.md`，方便日後回顧。
- 不得引入第 3 節以外的重量級依賴；確有需要時先寫 ADR 並詢問。

---

## 3. 技術棧（固定，不得替換）

| 類別 | 技術 | 備註 |
|---|---|---|
| 語言 | Java 17 | 善用 record、switch expression、text block |
| 框架 | Spring Boot 3.2.x | |
| 微服務 | Spring Cloud 2023.0.x | Gateway、OpenFeign、CircuitBreaker（Resilience4j）、**Spring Cloud Kubernetes**（服務發現與 ConfigMap 設定） |
| ORM | MyBatis（mybatis-spring-boot-starter 3.x） | 使用 XML Mapper；**不使用 MyBatis-Plus** |
| 資料庫 | MySQL 8 | Schema 版本控管使用 Flyway |
| 快取／分散式鎖 | Redis 7 | 客戶端：Spring Data Redis + Redisson（分散式鎖） |
| 訊息佇列 | RocketMQ 5.x | rocketmq-spring-boot-starter |
| 部署 | Kubernetes | Kustomize（base + overlays） |
| 建置 | Maven 多模組 | |
| 其他 | Lombok、MapStruct、springdoc-openapi、Micrometer（Prometheus）、Micrometer Tracing | |
| 測試 | JUnit 5、Mockito、AssertJ、Testcontainers | |

> 服務發現選用 Spring Cloud Kubernetes，而非 Nacos／Eureka，以減少額外元件。若要改變，先寫 ADR。

---

## 4. Phase 1：PRD 撰寫要求

以**繁體中文**撰寫 `docs/PRD.md`，至少包含以下章節：

1. 背景與目標（業務目標、成功指標）
2. 名詞定義（活動、玩法、人群、觸達任務、通道、頻控……）
3. 角色（營運人員、終端用戶、系統）
4. 使用情境／User Stories
5. 功能需求：依「活動模組／人群圈選／觸達」分類，標註優先級 P0／P1／P2
6. 業務規則：活動狀態機、庫存與預算規則、優惠疊加或互斥、頻控規則、勿擾時段
7. 非功能需求：效能目標（QPS、批量觸達規模與時限）、可用性、一致性、安全性；數字可先做合理假設並標註「假設」
8. 數據指標與事件追蹤：參與率、核銷率、送達率、點擊率、轉換率
9. 範圍外（Out of Scope）
10. 風險與待決問題

### 建議的最低功能範圍（可在 PRD 中擴充）

**活動模組**
- 活動 CRUD 與狀態機：草稿 → 待審核 → 已發布 → 進行中 → 已結束／已下線
- 至少兩種玩法：**限量優惠券領取**、**抽獎**（機率＋獎品庫存）；玩法以策略模式設計，可擴充
- 參與門檻：會員等級、新客、指定人群
- 庫存與預算控制、每人限領或限參與次數
- 防刷：限流、黑名單、冪等
- 參與記錄與發獎（優惠券發到用戶券包）

**人群圈選**
- 標籤與條件規則樹（AND／OR，屬性＋行為條件）
- 靜態人群（快照）與動態人群（即時判斷）
- 條件版本化

**觸達**
- 觸達任務：定時批量、事件觸發（例：加購未結帳、優惠券即將到期）
- 訊息模板與變數替換
- 通道：App Push、SMS、Email、站內信（外部通道以 mock 模擬）
- 頻率控制（每用戶每日上限）、勿擾時段、同任務去重
- 回執（送達／開啟／點擊）與轉換追蹤

---

## 5. 系統架構

### Maven 模組

```
marketing-platform/
├── pom.xml                     # parent，統一管理版本（dependencyManagement）
├── marketing-common/           # 共用：統一回應、錯誤碼、例外、ID 產生器、工具
├── marketing-api/              # Feign client 介面與跨服務 DTO
├── marketing-gateway/          # Spring Cloud Gateway：路由、鑑權、限流     :8080
├── campaign-service/           # 活動模組                                  :8081
├── audience-service/           # 人群圈選、用戶標籤                         :8082
├── reach-service/              # 觸達：任務、模板、頻控、通道發送、回執       :8083
├── mock-service/               # 模擬：用戶資料、行為事件、外部通道商         :8089
├── deploy/
│   ├── docker-compose.yml      # 本機 MySQL / Redis / RocketMQ
│   └── k8s/                    # Kustomize base + overlays (local / prod)
├── scripts/                    # 壓測腳本、示範資料、demo 腳本
└── docs/
    ├── PRD.md
    ├── design/
    ├── adr/
    ├── progress.md
    └── ai-log.md
```

### 服務內部分層（每個 service 一致）

```
com.example.marketing.<service>
├── interfaces/        # controller、request/response DTO、MQ consumer 入口
├── application/       # 應用服務：流程編排、交易邊界
├── domain/            # 領域模型、領域服務、策略介面（不依賴框架）
└── infrastructure/    # MyBatis mapper、Redis、MQ producer、Feign 實作、設定
```

- 依賴方向：interfaces → application → domain ← infrastructure
- domain 層不得引用 Spring、MyBatis、Redis 等框架類別

### 服務間通訊
- 同步查詢走 OpenFeign，並加上 timeout 與熔斷
- 狀態變更與大量任務一律走 RocketMQ 非同步
- **禁止跨服務直接存取他人資料庫**

---

## 6. 關鍵技術設計原則

### 6.1 高併發參與（campaign-service）
- 庫存扣減：Redis Lua 腳本原子執行「檢查庫存＋檢查每人限額＋扣減」
- 扣減成功後送 MQ，非同步寫入 MySQL；另設對帳任務修正 Redis 與 DB 的差異
- 活動開始前預熱：庫存與活動設定載入 Redis
- 必須附**超賣測試**：例如庫存 100、1000 個併發請求 → 成功數恰好為 100

### 6.2 冪等
- 對外寫入 API 支援 `Idempotency-Key` header，或使用業務唯一鍵
- DB 以唯一索引兜底（例：`uk_campaign_user_seq`）
- MQ consumer 必須冪等：記錄已處理的訊息 key，或以業務唯一鍵判斷

### 6.3 RocketMQ
- Topic 命名：`MKT_<DOMAIN>_<EVENT>`，例：`MKT_USER_EVENT`、`MKT_CAMPAIGN_PARTICIPATED`、`MKT_REWARD_GRANT`、`MKT_REACH_DISPATCH`、`MKT_REACH_RECEIPT`
- Consumer Group：`GID_<SERVICE>_<PURPOSE>`
- 本地 DB 變更與發送訊息需要一致時，使用**交易訊息**或 **Outbox 表**，並在 ADR 說明選擇
- 定時觸達可使用延遲訊息（RocketMQ 5 定時訊息）或「任務表＋排程掃描」，在 ADR 說明
- 消費失敗依重試策略處理，超過次數進死信佇列（DLQ），並提供查詢與重送方式

### 6.4 觸達（reach-service）
- 批量任務流程：取得人群快照 → 分片（例：每片 500 人）→ 每片送一則 `MKT_REACH_DISPATCH` → 消費端逐人檢查頻控與勿擾時段 → 呼叫通道
- 頻控：Redis 計數，key 帶日期並設 TTL
- 每個通道各自限流（模擬供應商的 QPS 上限），失敗時退避重試
- 多副本環境下排程必須搭配分散式鎖（Redisson），避免重複執行

### 6.5 Redis Key 規範
- 格式：`mkt:<service>:<biz>:<id...>`，例：`mkt:campaign:stock:{campaignId}:{prizeId}`、`mkt:reach:freq:{userId}:{yyyyMMdd}`
- 除了明確的常駐設定，**所有 key 都必須設定 TTL**
- 所有 key 集中定義在各服務的 `RedisKeys` 類別，禁止散落各處的字串

### 6.6 資料庫規範
- 每個服務獨立 schema：`mkt_campaign`、`mkt_audience`、`mkt_reach`
- 字元集 `utf8mb4`；主鍵 `id BIGINT`（Snowflake），不使用自增主鍵
- 共通欄位：`created_at`、`updated_at`、`version`（樂觀鎖）、需要時加 `deleted`
- 時間以 UTC 儲存；金額使用 `DECIMAL(18,2)`，Java 端使用 `BigDecimal`
- 不使用外鍵；索引設計寫在 ERD 文件中
- Flyway migration：`V<版本>__<描述>.sql`；**已合入的 migration 不得修改**，只能新增

---

## 7. 程式碼規範

- 識別字、註解、commit message 使用**英文**；文件使用繁體中文
- DTO 優先使用 `record`；Entity 可用 Lombok（避免在 Entity 上使用 `@Data`）
- 物件轉換使用 MapStruct
- 參數驗證：Jakarta Validation（`@Valid`、`@NotNull`……）
- 統一回應格式：`ApiResponse<T>{ code, message, data, traceId }`
- 例外：`BizException(ErrorCode)` 搭配 `@RestControllerAdvice` 統一處理；錯誤碼依服務分段（例：campaign 1xxxx、audience 2xxxx、reach 3xxxx）
- `@Transactional` 只放在 application 層；**交易內不得進行遠端呼叫或發送非交易 MQ 訊息**
- MyBatis：SQL 寫在 `resources/mapper/*.xml`；禁止用 `${}` 拼接使用者輸入；批量寫入使用 `<foreach>` 並控制批次大小
- Log：使用 SLF4J，禁止 `System.out`；手機、Email 等個資需遮罩；log 必須帶 traceId
- 設定：敏感資訊不得寫進程式碼或 git，透過環境變數或 K8s Secret 注入
- API：RESTful，路徑前綴 `/api/v1/`；管理端 `/api/v1/admin/**`，用戶端 `/api/v1/app/**`；提供 OpenAPI 文件
- Commit：Conventional Commits（`feat:`、`fix:`、`test:`、`docs:`、`refactor:`、`chore:`）

---

## 8. 常用指令

```bash
# 第一次：建立本機密碼檔（git-ignored），把 change-me 換成實際密碼；預設 port 被佔用時改 MKT_DB_PORT / MKT_REDIS_PORT
cp deploy/.env.example deploy/.env

# 啟動本機依賴（MySQL / Redis / RocketMQ，含 topic 初始化）
docker compose -f deploy/docker-compose.yml up -d

# 全專案建置與測試
mvn clean verify

# 只建置單一服務（連同其依賴的模組）
mvn -pl campaign-service -am clean verify

# 本機啟動單一服務
mvn -pl campaign-service spring-boot:run -Dspring-boot.run.profiles=local

# 打包映像檔（以 Jib 或 Dockerfile，於 M7 確定）
mvn -pl campaign-service -am package -DskipTests

# 部署到本機 K8s（kind / minikube）
kubectl apply -k deploy/k8s/overlays/local
```

> 本機沒有全域 `mvn` 時，以專案內的 `./mvnw` 取代（參數相同）。整合測試（`*IT`，由 failsafe 執行）需要 Docker。
>
> 新增或變更指令時，同步更新本節。

---

## 9. Phase 2 實作里程碑

依序進行；每個 Milestone 都必須符合第 10 節的完成定義才能進入下一個。

| # | 內容 |
|---|---|
| M0 | 專案骨架：多模組 parent pom、common、docker-compose、Flyway、Actuator health、統一回應與例外 |
| M1 | 活動 CRUD、狀態機、審核流程、活動預熱 |
| M2 | 參與：優惠券領取＋抽獎、Redis Lua 扣庫存、冪等、防刷、非同步落庫、對帳、發獎 |
| M3 | 人群：標籤、規則樹、靜態快照、動態判斷、條件版本化 |
| M4 | 觸達基礎：模板、定時批量任務、分片派發、mock 通道、回執 |
| M5 | 進階觸達：事件觸發（行為事件來自 mock-service）、頻控、勿擾時段、去重、轉換追蹤 |
| M6 | Gateway：路由、JWT 鑑權（管理端與用戶端分開）、限流 |
| M7 | 可觀測性（Prometheus 指標、traceId）、K8s manifests（Deployment、Service、ConfigMap、Secret、HPA、readiness／liveness probe）、壓測腳本 |
| M8 | README、完整 demo 腳本（從建立活動 → 圈人 → 觸達 → 用戶參與 → 查看成效） |

---

## 10. 完成定義（Definition of Done）

一個 Milestone 完成需同時符合：

- [ ] `mvn clean verify` 全部通過
- [ ] 領域規則有單元測試：庫存、限額、狀態機、規則樹判斷、頻控
- [ ] 主要流程有整合測試（Testcontainers：MySQL、Redis、RocketMQ）
- [ ] 併發相關功能有併發測試（例如超賣測試）
- [ ] OpenAPI 文件與 `docs/design/` 同步更新
- [ ] `docs/progress.md` 已更新
- [ ] 沒有遺留 TODO；如果有，需記錄在 progress 的「已知問題」

---

## 11. 禁止事項

- 未經使用者確認就跳過 Gate 進入下一階段
- 替換第 3 節的技術棧
- 修改已合入的 Flyway migration
- 跨服務直接存取資料庫
- 在 DB 交易內呼叫遠端服務
- 寫死密碼、token、連線字串
- 為了讓測試通過而刪除或弱化測試
