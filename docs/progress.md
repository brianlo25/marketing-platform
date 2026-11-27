# 專案進度

最後更新：2026-11-27

## 目前階段

**Phase 2 – M0 專案骨架**：已完成，等待使用者確認後進入 M1（Gate）。

| 階段 | 狀態 |
|---|---|
| Phase 1-1 PRD | ✅ v1.1（v1.0 確認；v1.1 納入設計釐清 C1–C9） |
| Phase 1-2 設計（`docs/design/`、ADR 0001–0007） | ✅ 已確認 |
| M0 專案骨架 | ✅ 完成，待確認 |
| M1–M8 | 未開始 |

## 已完成

### M0（2026-11-27）

- **Maven 多模組**：parent 使用 Spring Boot 3.2.12、Spring Cloud 2023.0.6；統一管理 MyBatis starter 3.0.3、RocketMQ starter 2.3.1、Redisson 3.52.0（搭配 `redisson-spring-data-32`）、springdoc 2.5.0、MapStruct 1.6.3、Testcontainers 1.21.4。單元測試由 surefire 執行，`*IT` 由 failsafe 執行；測試 JVM 與 `spring-boot:run` 都固定使用 UTC。
- **移除** Spring Initializr 的單模組骨架（`src/`、`compose.yaml`、`HELP.md`、Boot 4.2.0 的 pom）。
- **marketing-common**：
  - `ApiResponse{code, message, data, traceId}`、`PageQuery`／`PageResult`、`CursorPage`
  - `ErrorCode`、`CommonErrorCode`（9xxxx）、`BizException`、`FieldViolation`
  - `GlobalExceptionHandler`：業務例外、參數驗證、JSON 格式錯誤、缺少 header、404、405、未預期錯誤（不洩漏內部訊息）
  - Jackson：`Long` 輸出為字串；`Instant` 輸出為 `+08:00`，輸入必須帶時區偏移
  - `BusinessClock`（Asia/Taipei 業務日）、`MaskUtils`（手機、Email 遮罩）、`TraceIds`
  - Snowflake `IdGenerator`＋Redis 租約 worker ID（ADR-0004），附 `idGenerator` health indicator（納入 readiness）
  - test-jar：`Containers`（MySQL、Redis 的 Testcontainers 定義）
- **marketing-api**：`MqTopics`、`ConsumerGroups`、`ServiceNames` 常數（依 04-mq 設計）。
- **服務骨架**：campaign（8081）、audience（8082）、reach（8083）都有四層 package、`application.yml`／`application-local.yml`、Flyway `V1__create_infrastructure_tables.sql`（`outbox_message`、`mq_consume_record`、`mq_dead_letter`）、Actuator readiness／liveness、Prometheus、springdoc、Micrometer Tracing（Brave）。gateway（8080，WebFlux）、mock-service（8089）只有健康檢查與指標。
- **deploy/docker-compose.yml**：MySQL 8.0.40（init script 建立 4 個 schema，每個服務一個只能存取自己 schema 的帳號）、Redis 7.4（AOF、密碼）、RocketMQ 5.3.2 namesrv＋broker＋topic 初始化（9 個 topic 依類型建立）。密碼放在 git-ignored 的 `deploy/.env`。
- **測試**：`mvn clean verify` 通過，共 30 個單元測試、25 個整合測試。
  - 單元：Snowflake（編碼、序號溢位、時鐘回撥容忍與拒絕、併發 32 萬筆不重複）、例外處理、Jackson 慣例、業務日邊界、遮罩、分頁、ID 自動設定
  - 整合（Testcontainers）：Redis worker 租約（不重複、TTL、被搶走時停止、過期判斷、啟停）；各服務 readiness／liveness、Flyway 建表、404 統一格式含 traceId、Prometheus 與 OpenAPI、worker 租約寫入 Redis
- **手動驗證**：compose 全部健康、topic 建立成功；campaign-service 以 local profile 連上 compose 的 MySQL／Redis 並正常啟動；確認 `mkt_campaign` 帳號無法讀取 `mkt_audience`。
- 同步更新：CLAUDE.md 第 8 節（`.env` 步驟、`./mvnw`）、ADR-0004（租約取得時機）、01-architecture §8.1。

## 進行中

- 無。等待使用者確認 M0。

## 下一步

1. **M1**：活動 CRUD、狀態機（domain 單元測試涵蓋所有轉換）、審核流程（含禁止自審、撤回）、狀態歷程、活動預熱（Redis）、狀態排程（Redisson 鎖）、Outbox relay（`MKT_CAMPAIGN_STATUS_CHANGED`）、管理端身分 header 與 `@RequireRole`。
2. M1 需要與 audience 的人群鎖定介面（提交審核時）：M1 先定義 Feign 介面與 port，audience 端在 M3 實作；M1 期間引用人群的活動提交時回傳「人群服務尚未提供」或以 stub 測試（將在 M1 開始時確認做法）。

## 已知問題

- **本機 TLS**：這台機器的 JVM 無法驗證 Maven Central 的憑證（疑似防毒或代理程式攔截 TLS，curl 走 Windows 憑證庫則正常）。目前以 `MAVEN_OPTS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` 執行 Maven。這是本機設定，沒有寫進 repo（Linux／CI 不適用）。
- **本機 port 衝突**：這台機器已有原生 `redis-server` 佔用 `127.0.0.1:6379`，本機 `deploy/.env` 把 compose 的 Redis 改到 16379。
- **本機 Docker 磁碟 I/O 很慢**：compose 的 MySQL 第一次初始化約需 4–5 分鐘；測試容器改用 tmpfs，不受影響。
- RocketMQ 沒有官方 Testcontainers 模組，M2 需要自建 `GenericContainer` 封裝（broker 對外位址需配合 port mapping），可能是整合測試的不穩定來源。
- mock-service 在 M0 沒有資料庫；`mkt_mock` schema 已由 compose 建立，資料表在 M2 起依功能加入。
- Spring Cloud Kubernetes（服務發現、ConfigMap）尚未加入依賴，會在第一次需要 Feign 呼叫（M1／M2）時加入，K8s manifests 在 M7。
- git 目前沒有任何 commit。
