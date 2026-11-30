# Marketing Platform（電商行銷活動系統）

以「**活動模組**」與「**觸達**」為兩大基底的微服務行銷系統：營運可以建立限量領券、抽獎等活動，圈選人群，透過推播、簡訊、Email、站內信定時或依事件觸達用戶，並追蹤送達、點擊、參與、核銷與轉換。

- 需求：[`docs/PRD.md`](docs/PRD.md)（含 5.5 驗收條件、10 風險與待決問題）
- 設計：[`docs/design/`](docs/design/README.md)（架構、ERD、API、MQ、Redis Key、ES Index）與 [`docs/adr/`](docs/adr)
- 進度與已知問題：[`docs/progress.md`](docs/progress.md)；AI 協作紀錄：[`docs/ai-log.md`](docs/ai-log.md)

## 架構

```mermaid
flowchart LR
    C[App／營運後台] --> GW[marketing-gateway :8080<br/>路由・JWT・限流]
    GW --> CMP[campaign-service :8081<br/>活動・參與・發獎・核銷]
    GW --> AUD[audience-service :8082<br/>標籤・人群・快照]
    GW --> RCH[reach-service :8083<br/>模板・任務・頻控・通道・回執]
    GW -. local .-> MOCK[mock-service :8089<br/>會員・行為・訂單・通道商・token]
    CMP -- Feign --> AUD
    RCH -- Feign --> AUD
    RCH -- Feign --> CMP
    RCH -- Feign --> MOCK
    AUD -- Feign --> MOCK
    CMP & AUD & RCH & MOCK <--> MQ[(RocketMQ 5)]
    CMP & AUD & RCH --- DB[(MySQL 8<br/>每服務一個 schema)]
    CMP & AUD & RCH & GW --- R[(Redis 7)]
    AUD & RCH --- ES[(Elasticsearch 8<br/>讀取模型)]
```

| 模組 | 說明 |
|---|---|
| `marketing-common` | 統一回應與錯誤碼、例外處理、Snowflake ID、outbox、MQ 消費基底（重試／DLQ）、稽核、冪等、分散式鎖、ES index 管理與重建框架 |
| `marketing-api` | Feign client 介面、跨服務 DTO、MQ topic／consumer group 常數 |
| `marketing-gateway` | Spring Cloud Gateway：路由、admin／app 兩組 JWT、Redis 限流、身分 header 注入 |
| `campaign-service` | 活動 CRUD、狀態機與審核、預熱、領券與抽獎（Redis Lua 扣庫存）、冪等與防刷、非同步落庫與對帳、發獎、券到期提醒、核銷、成效統計 |
| `audience-service` | 標籤、規則樹（AND／OR、屬性＋行為）、版本化、`mkt_user_profile`（ES）圈人與預估、靜態快照、動態判斷 |
| `reach-service` | 模板、定時批量與事件觸發任務、分片派發、頻控、勿擾、去重、通道限流與重試、回執、轉換歸因、`mkt_reach_record`（ES）明細與彙總 |
| `mock-service` | 模擬會員資料、行為事件、訂單付款、4 個通道商（延遲／失敗率／QPS／回執）、開發用 JWT |

技術棧：Java 17、Spring Boot 3.2、Spring Cloud 2023.0（Gateway、OpenFeign、Resilience4j、Kubernetes）、MyBatis、MySQL 8＋Flyway、Redis 7＋Redisson、RocketMQ 5、Elasticsearch 8、Kustomize、JUnit 5＋Testcontainers。

## 本機啟動

需要：JDK 17、Docker（Desktop）、Python 3.9+（demo 與壓測腳本，只用標準函式庫）。以下指令在 repo 根目錄執行；Windows 請用 Git Bash。

```bash
# 1. 本機設定（密碼、JWT 金鑰），檔案不進 git
cp deploy/.env.example deploy/.env        # 把每個 change-me 換成自己的值；JWT 金鑰至少 32 字元

# 2. 中介軟體：MySQL、Redis、RocketMQ（含建立 topic）、Elasticsearch
docker compose -f deploy/docker-compose.yml up -d

# 3. 建置並啟動 5 個服務（local profile，log 在 logs/）
./mvnw -B -DskipTests package
scripts/run-local.sh start
scripts/run-local.sh status
```

- 本機已有 MySQL／Redis 佔用預設 port 時，在 `deploy/.env` 調整 `MKT_DB_PORT`、`MKT_REDIS_PORT`。
- 只啟動單一服務：`./mvnw -pl campaign-service spring-boot:run -Dspring-boot.run.profiles=local`。
- OpenAPI：各服務的 `http://localhost:<port>/swagger-ui.html`。
- **營運後台**：`http://localhost:8080/console/`（PLT-014、ADR-0011）。在「登入身分」按「一鍵建立 demo 三個身分」取得營運、審核主管、系統管理員的開發用 token（只在 local），之後依首頁的「Demo 流程」操作：建立人群 → 建立活動 → 切換審核主管核准 → 建立觸達 → 「用戶模擬」頁開啟／點擊推播、領券、下單 → 查看成效。後台是 Gateway 的靜態頁（原生 JavaScript，不需要 Node.js），所有操作都呼叫同一組 API；關閉方式：`MKT_GATEWAY_CONSOLE_ENABLED=false`。
- 停止：`scripts/run-local.sh stop`（依序呼叫各服務的 `/actuator/shutdown` 正常關機，釋放 worker ID 租約、關閉 MQ consumer；沒回應或 45 秒內未結束才強制終止；這個端點只在 local profile 開放）、`docker compose -f deploy/docker-compose.yml down`。

## Demo

```bash
python scripts/demo.py              # 完整情境（PRD 4.4），全部經過 Gateway
python scripts/demo.py --skip-rush  # 不含最後的搶券壓測
```

| 步驟 | 內容 |
|---|---|
| 0 | mock 產生 30 個新客；20 人加購、其中 5 人已下單 |
| 1 | 人群 A：近 7 天有加購 AND 近 30 天沒有付款訂單 → ES 預估人數 → 靜態快照 |
| 2 | 限量券活動「新客 100 元券」（庫存 100、每人 1 張、門檻：新客＋人群 A）→ 提交 → 核准（預熱） |
| 3 | 對人群 A 的推播任務（轉換目標＝參與該活動）→ 分片派發 → mock 推播商送達回執 |
| 4 | 用戶開啟、點擊推播並參與領券；人群外的用戶被拒絕 |
| 5 | 部分得券用戶用券下單 → 券核銷 |
| 6 | 活動成效（參與、發放、核銷率、預算）與任務成效（送達、開啟、點擊、轉換，含 ES 彙總） |
| 7 | 1,000 個併發請求搶 100 張券，成功數恰好 100 |

demo 會暫時關閉勿擾時段（避免夜間執行時推播被延後），結束時還原。

## 壓測

```bash
python scripts/loadtest/participation_rush.py --stock 100 --users 1000 --concurrency 200
python scripts/loadtest/participation_rush.py --via-gateway     # 經過 Gateway（每 IP 20／秒的限流會生效）
python scripts/loadtest/batch_reach.py --users 100000           # 10 萬則站內信，期限 5 分鐘（PRD 7.1）
```

兩個腳本都輸出 JSON 結果（QPS、p50／p90／p99、結果分布、成功率／送達時間），不符合預期時以非 0 結束。`batch_reach.py --audience-id <id>` 可重用已匯入的人群，只量測觸達。

**本機實測（2026-11-28，Windows 10、16 GB RAM；docker-compose：5 個服務各 320 MB heap，執行時主機可用記憶體約 0.6 GB；K8s：Docker Desktop 單節點，VM 8 GB／5 CPU，local overlay）**

| 項目 | 結果 |
|---|---|
| demo（PRD 4.4） | docker-compose 與 K8s 都全部步驟通過：人群 A 15 人（ES 預估與快照一致）、推播送達 15、點擊 15、參與 15 全部得券、人群外用戶被拒（11006）、7 張券核銷、任務轉換 15、ES 彙總與 MySQL 報表一致 |
| 搶券（1,000 人、庫存 100、200 併發，直打 campaign-service） | 成功數恰好 100、無超賣；約 230 QPS，p50 791 ms／p99 1,479 ms，成功率 100%（機器忙碌時有一次出現 200 個「系統忙碌」11015，仍然恰好 100 成功） |
| 批量觸達（10 萬則站內信） | **K8s：243 秒全部送達（約 411 則／秒），符合 PRD 7.1 本機目標 5 分鐘**。優化前在 docker-compose 為 315–333 秒；瓶頸與修正見 `docs/progress.md`（站內信限流等待、頻控批次化與冪等、批次寫入逾時） |
| K8s 部署（`kubectl apply -k deploy/k8s/overlays/local`） | 11 個 workload 全部就緒、HPA 依 CPU 自動擴縮（local 上限 1）、Spring Cloud Kubernetes 讀取 ConfigMap、traceId 經 Gateway 進入服務 |

## 測試

```bash
./mvnw clean verify                            # 全部：單元測試＋整合測試（Testcontainers，需要 Docker）
./mvnw -pl campaign-service -am clean verify   # 單一服務
```

整合測試以 Testcontainers 啟動 MySQL、Redis、RocketMQ、Elasticsearch，涵蓋超賣、併發參與、重複消費冪等、ES mapping 與規則樹轉 query、頻控併發、Gateway 鑑權與限流、traceId 貫穿 HTTP 與 MQ 等。

## Kubernetes

```bash
cp deploy/k8s/overlays/local/secrets.env.example deploy/k8s/overlays/local/secrets.env   # 填值，不進 git
scripts/build-images.sh --kind            # 或 --minikube；映像 tag marketing/<module>:local
kubectl apply -k deploy/k8s/overlays/local
kubectl -n marketing get pods
# Gateway：NodePort 30080，或 kubectl -n marketing port-forward svc/marketing-gateway 8080
```

`base` 為 4 個應用（Deployment、Service、HPA、ConfigMap、probes、RBAC）；`overlays/local` 加上 mock-service 與單節點中介軟體；`overlays/prod` 假設中介軟體為託管服務、以 Ingress 對外。見 [ADR-0010](docs/adr/0010-container-images-and-kubernetes-layout.md)。

## 主要設計重點

- **不超賣**：Redis Lua 原子檢查「庫存＋每人限額＋預算」並扣減，結果以交易訊息非同步落庫，對帳任務修正 Redis 與 DB 差異（ADR-0002）。
- **一致性**：本地 DB 變更與事件用 outbox（ADR-0001）；MQ 消費端以業務唯一鍵冪等，失敗重試後進應用層 DLQ，可查詢與重送（ADR-0005）。
- **ES 是讀取模型**：MySQL 為權威來源；事件只帶 ID，消費端回讀 MySQL 以 external version 寫入，可全量重建並切換 alias（ADR-0008）；規則樹轉成 ES 候選查詢、最終資格仍以 MySQL 判斷（ADR-0009）。
- **觸達**：快照分片（每片 500 人）派發；頻控（Redis 計數、帶業務日與 TTL）、勿擾延後、去重、通道全叢集限流與退避重試、送達／開啟／點擊回執、72 小時最後點擊轉換歸因。
- **安全**：admin／app 兩組 JWT；Gateway 移除偽造的身分 header；`/internal/**` 不對外；密碼與金鑰只來自環境變數或 K8s Secret。
