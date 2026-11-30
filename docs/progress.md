# 專案進度

最後更新：2026-11-30

## 目前階段

**依新版 CLAUDE.md（加入 Elasticsearch、全程自主執行）從 Phase 1 重新執行。** 既有成果作為起點：每個階段對照新版要求修訂，已完成且仍符合要求的部分保留。

| 階段 | 狀態 |
|---|---|
| Phase 1-1 PRD | ✅ v1.4（加入 ES 讀取模型；新增 5.5 驗收條件） |
| Phase 1-2 設計（`docs/design/`、ADR 0001–0009） | ✅ 加入 ES Index 設計（06-es-index、ADR-0008、0009） |
| M0 專案骨架 | ✅ 已補 ES（docker-compose、共用 index 管理與重建框架、Testcontainers） |
| M1 活動 CRUD、狀態機、審核、預熱 | ✅ 完成（不涉及 ES） |
| M2 參與、扣庫存、冪等、防刷、落庫、對帳、發獎 | ✅ 完成（不涉及 ES） |
| M3 人群 | ✅ 已補 `mkt_user_profile`、同步、規則樹轉 ES query、ES 預估與快照、重建 |
| M4 觸達基礎＋`mkt_reach_record` | ✅ 完成 |
| M5 進階觸達＋成效彙總（ES aggregation） | ✅ 完成 |
| M6 Gateway（路由、JWT、限流、開發 token） | ✅ 完成 |
| M7 可觀測性、K8s manifests、壓測腳本 | ✅ 完成 |
| M8 README、demo（本機完整環境實測） | ✅ 完成 |
| M8 後續：簡易營運後台（PLT-014，ADR-0011） | ✅ 完成（2026-11-30） |

## 已完成

### 本機停止腳本改為正常關機（2026-11-30）

- **問題**：`scripts/run-local.sh stop` 以 `kill` 結束服務，在 Windows（Git Bash）會直接終止 `java.exe`，Spring 的正常關機流程不會執行：worker ID 租約沒有釋放（留下過期列，60 秒後可被接手，不影響正確性）、處理中的請求被中斷、RocketMQ 要等心跳逾時才重新分配 queue。
- **修正**：五個服務的 `application-local.yml` 開放 `/actuator/shutdown`（只限 local profile；K8s 使用 `kubernetes` profile 並以 SIGTERM 停止）；`stop` 依 Gateway → reach → campaign → audience → mock 送出關機請求，每個最多等 45 秒，沒回應或逾時才 `kill`，輸出會標明是正常停止或強制終止。
- **驗證**：以舊設定執行中的服務走強制終止路徑；重新打包後五個服務都記錄 `Graceful shutdown complete`，共約 10 秒，執行中的租約在關機時刪除。
- 本機風險：shutdown 端點沒有驗證，任何能連到本機 port 的程式都能關閉服務；只在 local profile 開放，視為本機開發可接受。

### worker ID 租約被接手時自動換 ID（2026-11-30，ADR-0012 實作補充）

- **原因**：續約得到 `TAKEN`（租約過期後被新實例接手）時原本永久停用。停用實例的 HTTP 流量會被移走，但 Pod 不會重啟，MQ 消費與排程仍持續執行並在需要新 ID 時失敗，連寫入應用層 DLQ 也會失敗；若重試佇列（預設 1 個 queue）分配給它，整個 group 的重試都會進原生 `%DLQ%`。
- **修正**：`TAKEN` 時先停用舊 ID，再以與啟動時相同的原子方式租用另一個空的 worker ID；全部被占用時暫時停用、每 20 秒再試。worker ID、續約時間、是否持有改為單一不可變物件發布，避免讀到新舊混雜的狀態。
- **測試**：`DatabaseLeaseWorkerIdProviderIT` 改為 13 個（被接手時換 ID 並以新 ID 產生、全部占用時停用並在有空位時恢復；另一個實例的租約不受影響的檢查都保留）。`mvn -pl marketing-common clean verify` 通過；這次只修改 common 的 `LeaseWorkerIdProvider`，各服務沒有重跑。
- 「停頓超過 20 秒可能產生重複 ID」維持接受：需要停頓剛好落在 `nextId()` 檢查租約與讀時間戳記之間（數十奈秒），估計每次超過 20 秒的停頓低於 10⁻⁷，見 ADR-0012 後果。

### 快照清理與認領的死結修正（2026-11-30）

- **問題**：全量建置時 `SnapshotIT.concurrentWorkersComputeEachSnapshotOnce` 出現 MySQL 死結。快照排程的兩個清理語句（`resetStale`、`failStaleImports`）是以 `idx_status_heartbeat` 範圍掃描的 UPDATE，在 REPEATABLE READ 下先鎖索引記錄再鎖資料列；同時其他副本的 `claim`（以及 progress、complete）依主鍵更新，先鎖資料列再改狀態索引，加鎖順序相反形成死結。正式環境多副本每 5 秒同時執行，同樣會發生：InnoDB 回滾其中一方，資料不會損壞，但該輪排程中斷。這是既有問題，與 ADR-0012 無關。
- **修正**：清理改為先以不加鎖的 SELECT 找出 id，再逐筆以 `WHERE id = ?` 更新並重新檢查條件，所有寫入都先鎖主鍵，順序一致、不會形成循環；每輪最多處理 100 筆，其餘下一輪（5 秒）處理。
- **測試**：`SnapshotIT.staleSweepsAndClaimsNeverDeadlock`（3,000 筆已完成快照使狀態索引具篩選性，清理迴圈與持續的認領同時執行）；在修正前的程式上確認會出現死結，修正後 `SnapshotIT` 7 個全部通過。

### Snowflake worker ID 改用資料庫租約（2026-11-30，ADR-0012 取代 ADR-0004）

- **原因**：以「不能產生重複 ID」為第一優先重新評估。Redis 的持久化與非同步複製可能讓租約憑空消失（最多 20 秒的重疊窗口），且 Redis 不可用時無法產生 ID；改在各服務自己的 MySQL schema 保存租約，提交後即持久化，也不多一個失敗點。
- **實作**：`id_worker_lease` 表（campaign／audience／reach 的 `V5__create_id_worker_lease.sql`，主鍵為 worker ID）；`LeaseWorkerIdProvider`（租約生命週期，與儲存無關）＋`WorkerLeaseStore`＋`MyBatisWorkerLeaseStore`（SQL 在 `mapper/common/WorkerLeaseMapper.xml`，到期用資料庫時鐘）。移除 Redis 實作與 `CommonRedisKeys`。TTL 60 秒、每 20 秒續約、40 秒停用不變；mock-service 仍用固定 worker ID。
- **測試**：`DatabaseLeaseWorkerIdProviderIT`（12 個，真實 MySQL＋實際部署的 migration；包含 8 個實例同時搶同一個 ID 只有 1 個成功、過期後才可接手、斷線超過租約後恢復）；`IdGeneratorAutoConfigurationTest` 改為資料庫版；各服務 `*ApplicationIT` 改為檢查資料庫租約。
- **建置**：全量 `mvn clean verify` 中 common、gateway、campaign 通過；audience 因既有的快照清理死結失敗（見下一節，另一個 commit 修正），修正後 `audience-service,reach-service,mock-service` 重跑通過。合計 345 個測試、0 失敗。
- **prod 前提**（ADR-0012）：MySQL 須提交即持久（`innodb_flush_log_at_trx_commit=1`、`sync_binlog=1`），主從切換不可遺失已提交的交易。
- 文件：ADR-0012、ADR-0004 標為已取代、`02-erd`、`05-redis-keys`、`01-architecture`、`design/README`、`IMPLEMENTATION.md`。

### Snowflake worker ID 租約在 Redis 恢復後自動取回（2026-11-30，ADR-0004 實作補充）

- **問題**：續約時 key 不存在也被當成「被別人取得」而永久停用。Redis 斷線超過 60 秒（租約 TTL）時 key 會過期，恢復後所有服務的所有實例都停止產生 ID，readiness DOWN 但 K8s 不會重啟，需手動重啟。
- **修正**：`RedisLeaseWorkerIdProvider` 的續約腳本原子分辨「自己的（延長）」「不存在（`SET NX` 取回同一個 ID）」「別人的（停用）」；取回後恢復產生 ID。安全性說明見 ADR-0004 實作補充。
- **測試**：`RedisLeaseWorkerIdProviderIT` 新增 3 個（Redis 遺失 key 時取回、斷線超過租約後恢復、不搶別人的 key）；前兩個在修正前的實作上確認會失敗。`mvn -pl marketing-common clean verify` 通過。
- 未處理（已記在 ADR-0004）：Redis 遺失 key 到下一次續約之間（最多 20 秒）若有新實例取得同一個 ID，可能短暫重複；`TAKEN` 時仍需重啟。

### ADR 實作對照與文件補齊（2026-11-30）

- 新增 `docs/adr/IMPLEMENTATION.md`：每份 ADR 的決定對應到模組、class、方法與行號，以及驗證的測試；連結與行號以程式檢查過。
- 整理時發現兩處與 ADR 不一致並已處理：ADR-0005 第 4 點的原生 `%DLQ%` 運維說明原本沒寫，補在 `docs/design/04-mq.md` §9（查看與權限行為在本機 broker 實測：perm=2 可查詢、不可消費）；ADR-0008 重建等待實作為 6 秒（ADR 寫 5 秒），在 ADR 實作補充說明原因（須大於 5 秒的寫入目標快取）。

### M8 後續：簡易營運後台（2026-11-30，PRD v1.5 PLT-014、ADR-0011）

- **需求變更**：使用者要求加入前端頁面（原本 PRD 範圍外第 4 條）。先寫 ADR-0011，再把 PRD 改為 v1.5（新增 PLT-014 P1、驗收條件、修改範圍外第 4 條），設計文件 01 §1、§6 與 03 §0.1 同步更新。
- **做法**：Gateway 的靜態資源 `static/console/`（原生 HTML／CSS／ES modules，沒有新依賴、不需要 Node.js），網址 `http://localhost:8080/console/`。`ConsoleFilter`：`/console` 轉址、CSP（`script-src 'self'`、不允許 inline）、`nosniff`、`X-Frame-Options: DENY`、`no-cache`；`MKT_GATEWAY_CONSOLE_ENABLED=false` 時 404。
- **頁面**：登入身分（開發用 token／貼上 token、多身分切換）、首頁總覽、活動（列表、草稿表單含獎品、送審／撤回／核准／駁回／下線／預熱／延長／追加庫存／對帳、成效、狀態歷程、參與記錄）、人群（規則樹編輯器、人數預估、快照與成員、版本、引用、命中測試、CSV 匯入）、模板（含預覽）、觸達任務（定時／事件、排程／啟用／暫停／恢復／取消／結束、執行進度、成效漏斗、訊息明細、自動更新）、成效彙總（ES aggregation）、設定（頻控、勿擾、通道限流、活動設定、頻控稽核）、維運（黑名單、ES 索引與重建、DLQ 重送／忽略）、用戶模擬（參與、券包、訊息開啟／點擊、站內信、訂閱、mock 用戶／事件／訂單）。
- **測試**：`ConsoleFilterTest`（轉址、安全標頭、其他路徑不受影響、關閉時 404）、`GatewayConsoleIT`（不需 token 即可取得頁面、從 `app.js` 走訪全部 import 都能取得、缺檔 404、API 仍需 token）。
- **瀏覽器實測**：本機完整環境＋headless Chrome（DevTools protocol 腳本放在 scratchpad，不進 repo），只操作畫面完成 PRD 4.4：產生 5 個 mock 用戶與加購 → 規則樹圈人（預估 4 人＝快照 4 人）→ 建立活動並送審 → 用建立者核准被拒（403 自審）→ 切換審核主管核准、預熱、進入進行中 → 建立模板並預覽 → 推播任務送達 4／4 → 4 人點擊並參與全部中獎、人群外用戶被拒（11006）→ 用券下單 → 活動核銷 1（25%）、任務轉換 4、ES 彙總一致；其他頁面無錯誤。瀏覽器 console 只有上述兩個預期的 403。
- **實測中發現並修正**：(1) CSP `style-src 'self'` 擋下以 `setAttribute('style')` 設定的樣式（漏斗長條寬度），改用 CSSOM（`node.style.cssText`），維持嚴格 CSP；(2) 沒有 favicon 造成 404；(3) 「儲存並提交審核」失敗時的提示沒有原因，改為帶錯誤碼與訊息（冷啟動後第一次呼叫 audience 逾時回 10010）；(4) 窄欄的獎品表格、長 ID 的數字卡片、漏斗數字換行等版面問題。
- **建置**：`mvn clean verify` 第一次在 reach 整合測試出現上述偶發失敗（其他模組全部通過），修正後以 `mvn -pl reach-service,mock-service -am clean verify` 重跑通過。合計 337 個測試、0 失敗（common 55＋16、gateway 8＋11、campaign 89＋39、audience 34＋32、reach 14＋25、mock 2＋12）。
- **全量建置時修正的偶發測試**：`ScheduledReachIT.inAppBatchIsDeliveredOnceReportedAndSearchable` 在機器忙碌時失敗（任務仍是 RUNNING）。站內信寫入時即為 DELIVERED、分片隨後才標記完成，測試在「全部送達」後只跑一次排程就要求 COMPLETED；改為等待排程把任務完成（與正式環境的定期排程相同），最後的斷言不變。產品程式不受影響。

### M8 後續：K8s 實際部署與 10 萬人觸達優化（2026-11-28）

- **K8s 實際部署**（PLT-009）：在 Docker Desktop K8s（單節點）以 `kubectl apply -k deploy/k8s/overlays/local` 部署，11 個 workload 全部就緒；demo 經 Gateway NodePort 全部步驟通過；HPA 依 CPU 實際擴縮；Spring Cloud Kubernetes 讀取 ConfigMap（Gateway 的 mock 路由由 ConfigMap 開啟）。
- **10 萬則站內信 243 秒**（PRD 7.1 本機目標 300 秒；優化前 315–333 秒）。以新增的分片階段計時（`mkt_dispatch_phase_seconds`）找出瓶頸：
  1. 站內信通道限流（1,000／秒）的等待只有 10 秒：16 片同時搶名額時，排在後面的分片放棄並交給 MQ 退避重送（10 秒、30 秒、1 分鐘…），一次就有 340 次重試。改為在消費端最多等 60 秒（背壓），重試降到 18 次。
  2. 頻控從每片 500 次 Redis 往返改為 pipeline（每 100 個一組）；過程中發現原本就存在的問題：計數在寫入訊息前，Redis 已執行但回應逾時時，重送會重複計數。改為以訊息 dedup key 作標記讓計數與回補都冪等，pipeline 某組失敗時逐人重查也不會重複計數。
  3. 寫入 500 筆訊息與更新執行批次（熱點列）兩個語句在負載下超過 5 秒的 SQL 逾時，各自放寬到 30 秒（其他查詢維持 5 秒）。
- **部署時發現並修正的其他問題**：
  - `mqadmin` 失敗時 exit code 為 0，topic 初始化腳本原本的成功判斷與路由檢查都無效；改以輸出判斷。
  - CSV 匯入超過 5 分鐘時，排程的 `resetStale` 會把匯入快照當成中斷而重算（匯入快照沒有規則版本，NPE 後變成 FAILED），且匯入建立快照與認領之間也可能被排程搶走；排程不再處理匯入快照，匯入分批寫入並回報心跳，真的中斷的匯入標為 FAILED。快照成員的批次寫入放寬到 30 秒逾時。
  - startupProbe 在 Flyway migration 途中終止容器（見 ADR-0010 實作補充）。
  - reach 的記憶體上限太緊被 OOM；HPA 擴充把單一節點撐滿（local 上限改為 1）。
  - Gateway 連不到下游時回傳 Spring 預設格式的 500；改為 `ApiResponse` 格式的 503（`90007`），無路由 404、其他 500。
  - mock-service 閒置後第一次送事件查路由逾時；改為最多重試 3 次（同一個 eventId，下游去重）。
  - demo 對參與的暫時性拒絕（11003、11014、11015）依 API 規範以同一個 Idempotency-Key 重試。
- **測試**：`mvn clean verify` 全部通過，共 330 個測試、0 失敗（common 55＋16、gateway 4＋8、campaign 89＋39、audience 34＋32、reach 14＋25、mock 2＋12），約 19 分鐘。新增：Gateway 錯誤處理（單元）、匯入快照不被排程處理且中斷的匯入標為 FAILED（整合）、頻控批次結果與逐人一致（整合）、同一則訊息重試只計一次且回補一次（整合）。

### M8 README 與 demo（2026-11-28）

- **README**：架構圖、模組、本機啟動（`scripts/run-local.sh start|stop|status`）、demo、壓測、測試、K8s、設計重點與實測結果。
- **demo**（PLT-012）：`scripts/demo.py` 經 Gateway（mock 開發 token）完成 PRD 4.4 全部步驟；在本機完整環境實際執行通過（結果見 README）。順序與 PRD 4.4 的差異：人群 A 先於活動建立，因為活動的人群門檻在核准時要引用人群（快照）。
- **實際執行完整環境時發現並修正的問題**（整合測試都沒有涵蓋到）：
  1. `@Scheduled` 的預設值寫成 `10s`、`1h`，Spring 6.1 只接受毫秒或 ISO-8601（`PT10S`），三個服務啟動失敗；整合測試因為關閉排程而沒有發現。改為 ISO-8601，並新增 `ScheduledJobs` 測試工具：以 Spring Boot 的排程設定與 mock 依賴啟動各服務的排程類別，讓每個 `@Scheduled` 值都被解析。
  2. reach 的 `TaskScheduler`（應用服務）預設 bean 名稱 `taskScheduler` 與 Spring Boot 的排程器衝突，啟用排程時啟動失敗；改名為 `reachTaskScheduler`，上述測試同時涵蓋 bean 名稱衝突。
  3. RocketMQ 剛啟動時建立的第一個 topic 可能遺失（`updateTopic` 回報成功但 broker 仍在載入設定）；`init-topics.sh` 建立後逐一確認 name server 有路由，缺少就重建。
  4. App 的開啟／點擊原本只送出 MQ 回執，用戶點擊後立刻參與時，轉換消費端常比點擊回執先處理，15 人全部無法歸因；改為 API 內直接套用（同一交易寫 outbox），通道商回執仍走 MQ；整合測試加上「點擊後立即參與」的檢查。
  5. 批量派發時 reach 的 MQ 消費端（每個預設 20 執行緒）用光 20 條 DB 連線，管理 API 取不到連線（500）；各消費端設定 `consumeThreadNumber`（合計 37），連線池改為 50。
  6. 10 萬筆 CSV 匯入在本機超過 Gateway 預設 30 秒逾時（504）；匯入路由單獨設定 10 分鐘。
  7. 本機 MySQL 每次 commit 都 fsync，在 Docker Desktop 上 10 萬筆匯入要 214 秒；docker-compose（只限本機）改為 `innodb_flush_log_at_trx_commit=2`、`sync_binlog=0` 後為 18 秒。
  8. 腳本：每次請求建立 TLS context 在 200 併發下耗盡檔案控制代碼；網路錯誤改為記錄成失敗請求；long 以字串輸出需轉型；Windows 主控台以 UTF-8 輸出；demo 等 ES 讀取模型追上（連續兩次預估一致）再建快照、等券進入券包再下單。
- **測試**：共 325 個測試、0 失敗（common 55＋16、gateway 2＋8、campaign 89＋39、audience 34＋31、reach 14＋23、mock 2＋12）。M8 第一次全量 `mvn clean verify` 只有 `ScheduledReachIT` 一個偶發失敗（測試挑選用戶的問題，見 ai-log）；修正後 `mvn -pl reach-service,mock-service verify` 全部通過。修正後的第二次全量建置在 reach 整合測試階段因主機記憶體不足被系統中止（common、gateway、campaign、audience 與 reach 單元測試已通過），依規則沒有自動重跑，見已知問題。

### M7 可觀測性、K8s、壓測腳本（2026-11-28）

- **可觀測性**（PLT-008）：各服務與 Gateway 提供 `/actuator/prometheus`（技術指標＋設計 01 §7 的業務指標，例：`mkt_participation_total`、`mkt_reach_message_total`、`mkt_freq_capped_total`、`mkt_gateway_rate_limited_total`、`mkt_es_fallback_total`）；log pattern 帶服務名與 `traceId spanId`。traceId 的整條路徑都有整合測試：Gateway 把 `traceparent` 轉給服務並在自己的拒絕回應帶同一個 traceId；服務的 `ApiResponse.traceId` 與送出的 MQ 訊息沿用呼叫者的 trace；消費端延續訊息的 trace，寫出的下一個事件（outbox）也是同一個 traceId。
- **映像**（ADR-0010）：共用的 `deploy/docker/Dockerfile`（temurin 17 JRE、UID 10001、`MaxRAMPercentage=75`、UTC），`scripts/build-images.sh` 建置 5 個映像並可載入 kind／minikube；`.dockerignore` 只送出 jar。已實際建置 mock-service 映像並確認使用者、JVM 參數。
- **K8s manifests**（PLT-009）：Kustomize `base`（namespace、ServiceAccount＋唯讀 Role、`platform-config`、4 個應用的 Deployment／Service／HPA（CPU 70%、2–6）／ConfigMap，startup／readiness／liveness probe、`preStop`、rolling update、非 root、唯讀根目錄）＋`overlays/local`（mock-service、MySQL／Redis／RocketMQ／ES 單節點與建立 topic 的 Job、副本 1、Gateway NodePort 30080、Secret 由 git 忽略的 `secrets.env` 產生）＋`overlays/prod`（外部中介軟體位址、Ingress、registry 映像、Secret 由部署流程建立）。初始化腳本移到 `deploy/init/` 讓 docker-compose 與 local overlay 共用。兩個 overlay 都以 `kubectl kustomize` 驗證可正確產生。
- **Spring Cloud Kubernetes**：各服務與 Gateway 加入 `spring-cloud-starter-kubernetes-client-all`，只在 `kubernetes` profile 啟用 discovery 與 ConfigMap 設定（`optional:kubernetes:`）；不在叢集時不啟用，測試不受影響。
- **壓測腳本**（PLT-010，Python 3 標準函式庫）：`scripts/loadtest/participation_rush.py`（建立並發布限量券活動 → N 個用戶同時搶 → 輸出 QPS、p50／p90／p99、結果分布、成功率，並檢查成功數恰好等於庫存）；`scripts/loadtest/batch_reach.py`（匯入 N 人的 STATIC 人群 → 站內信任務 → 輪詢報表到全部送達，輸出時間與每秒則數，預設 10 萬人、期限 5 分鐘）；共用 `scripts/lib/mkt.py`（之後 demo 也使用）。實測結果在 M8 啟動完整環境後記錄。
- **測試**：`mvn clean verify` 通過，共 322 個測試、0 失敗（common 55＋16、gateway 2＋8、campaign 88＋39、audience 33＋31、reach 13＋23、mock 2＋12），約 14 分鐘。

### M6 Gateway（2026-11-28）

- **路由**（PLT-003）：Java DSL 路由表，服務以 `lb://` 名稱定址（本機 simple discovery，K8s 在 M7 改用 Spring Cloud Kubernetes）；`/api/v1/admin/{dlq|audit-logs|es}/{service}/**` 改寫後轉到對應服務；`/mock/**` 只在 `mkt.gateway.mock-routes=true`（local profile）時存在；`/internal/**` 一律 404（`90003`）。
- **JWT 鑑權**（PLT-004、ADR-0006）：admin（`mkt-admin`）與 app（`mkt-app`）各自的 HS256 金鑰；驗證簽章、`iss`、`exp`，admin 需要合法 `role`、app 的 `sub` 必須是用戶 ID；用錯類型的 token 被拒（401、`90001`，帶 traceId）。驗證後移除客戶端自帶的 `X-Admin-*`、`X-User-Id`、`X-Client-Ip` 與 `Authorization`，再注入 token 中的身分；`X-Device-Id` 以 token 的 `did` 為準，沒有時保留客戶端的值；`X-Client-Ip` 取 ingress 的 `X-Forwarded-For` 第一段（可設定是否信任）。
- **限流**（PLT-005、CMP-402）：Redis 每秒固定視窗（`mkt:gateway:rate:…`，TTL 2 秒），IP 規則在驗證 token 前、用戶／管理者規則在驗證後；預設參與 API 每 IP 20／秒、用戶端每 IP 200／秒與每用戶 20／秒、管理端每管理者 50／秒（PRD Q17）；超過回 429（`90005`、`Retry-After: 1`）；Redis 不可用時放行並計數。
- **開發用 token**（PLT-006）：mock-service `POST /mock/v1/tokens/admin`、`/app`（TTL 預設 60 分鐘、最長 1 天），只有 `mkt.mock.tokens.enabled=true`（local profile）時存在；金鑰由 `deploy/.env` 提供（`.env.example` 已加入欄位）。
- **測試**：`mvn clean verify` 通過，共 319 個測試、0 失敗（common 55＋16、gateway 2＋7、campaign 88＋38、audience 33＋31、reach 13＋22、mock 2＋12），約 12 分鐘。
  - Gateway 整合測試（Redis＋每個下游服務一個 echo server）：沒有／無效／過期／錯誤 issuer／缺 role／用錯類型的 token 都是 401 並帶 traceId；偽造的身分 header 被移除、身分只來自 token；路由表、服務別名改寫、`/internal/**` 404、未知路徑 404、mock 路由；同一 IP 60 個併發參與請求被限流、其他 IP 不受影響、同一用戶跨 IP 被限流、429 格式；固定時鐘下 30 次請求恰好放行 20 次且 key 有 TTL。
  - 單元：client IP 解析（信任與否、格式不符時退回連線位址、IPv6）；mock token API 只在開啟時存在。
  - mock：admin／app token 的 claim、issuer、TTL，彼此金鑰不通用，角色與 TTL 驗證。

### M5 進階觸達（2026-11-28）

- **事件觸發任務**（RCH-015、016、6.16）：EVENT 任務 DRAFT → ACTIVE ⇄ PAUSED → ENDED（啟用時鎖定人群過濾、結束時釋放）；觸發類型 `CART_ABANDONED`（延遲 10～1,440 分鐘，預設 30）、`COUPON_EXPIRING`（可限定活動）、`USER_REGISTERED`（P1）；冷卻期 1～168 小時（預設 24）、有效期間 `activeFrom`／`activeTo`。
  - 加購未結帳：`CART_ADD` 以 Redis `cart-pending` NX 排一個 `CART_CHECK` 定時訊息（已有等待中的檢查就不再排）；到期時若 t0 之後已付款（`last-paid`，取較大值）則不發；dedup key `E:{task}:{user}:{t0 分鐘}`。
  - 券到期：`MKT_COUPON_EXPIRING` 每張券一則（`E:{task}:{userCouponId}`），訊息有效期不超過券的到期時間。
  - 處理順序：人群過濾（`/internal/v1/audiences/match`）→ 冷卻期 → 聯絡資訊與變數（事件變數 `skuId`、`couponName`、`expireAt`）→ 共用的發送流程。冷卻期記錄開啟它的事件 dedup key，同一事件的重送或並行副本不會被當成重複。
- **頻控**（RCH-017、6.12）：Redis HASH＋Lua 原子檢查「通道上限＋全域上限（外部通道）」，站內信自成上限；key 帶業務日、TTL 48 小時；計數成功才送出，最終失敗（通道拒絕、重試用完、送達失敗回執）依 `freq_biz_date` 回補；稽核 API `GET /api/v1/admin/frequency/users/{userId}`。
- **勿擾時段**（RCH-018、6.13）：可設定時段（可跨午夜）、適用通道與延後抖動；任務的 `quietPolicy`：`DEFER` → `DEFERRED` 並送定時訊息，時段結束後重新檢查（頻控、有效期）再送出；`SKIP` → `SKIPPED(QUIET_HOURS)`；每分鐘補償遺失的延後定時訊息。
- **訂閱**（RCH-020）：App 端各通道開關；批量與單則發送都檢查，外部通道另看聯絡資訊的行銷同意。
- **去重**（RCH-012）：分片重送時已建立訊息的用戶不再建立、不再計頻控；事件以 dedup key 一則。
- **轉換追蹤**（RCH-019、6.17）：72 小時內最後點擊歸因；`ORDER_PAID`（含金額）歸給目標為 ORDER_PAID 的任務，參與（WIN／MISS）歸給目標為該活動的任務；`reach_conversion.uk_type_ref` 讓同一事件只算一次；報表與 `mkt_reach_record` 帶轉換數與金額。
- **活動下線連動**（RCH-021）：`MKT_CAMPAIGN_STATUS_CHANGED`（OFFLINE）暫停以該活動為目標的未完成任務；SCHEDULED 任務也可暫停（恢復時回到 SCHEDULED）。
- **成效彙總**（RCH-028）：`GET /api/v1/admin/reach-records/summary`，ES aggregation 依通道（terms）或業務日（date histogram）彙總發送、送達、開啟、點擊、轉換數、金額與比率；ES 不可用時以 MySQL 彙總單一任務。
- **campaign-service**（CMP-308～310）：每小時掃描 24 小時內到期且未提醒的券送 `MKT_COUPON_EXPIRING`；`ORDER_PAID` 核銷券（`coupon_redemption.uk_order`）並送 `MKT_COUPON_REDEEMED`；活動成效統計 API。
- **mock-service**（PLT-011）：`POST /mock/v1/orders` 記錄訂單並送出 `ORDER_PAID`（含使用的券）。
- **測試**：`mvn clean verify` 通過，共 308 個測試、0 失敗（common 55＋16、gateway 2、campaign 88＋38、audience 33＋31、reach 13＋22、mock 10），約 12 分鐘。
  - 單元：事件任務驗證與狀態機（觸發、延遲、冷卻期、有效期間）、頻控與勿擾設定規則、券核銷規則。
  - 整合：**頻控併發測試**（50 個併發請求只有上限數成功、全域上限跨通道、站內信自成上限、回補後可再送、key 有 TTL）；三個站內信任務對同一人群，第三個全部 `FREQ_CAPPED`、取消訂閱的用戶 `UNSUBSCRIBED`、重送分片不重複計數；勿擾 DEFER／SKIP 與補償後送出；加購未結帳（已付款不發、人群外 `AUDIENCE_MISMATCH`、冷卻期內 `DUPLICATE`、重送不重複）；券到期每張券一則且變數正確；點擊後下單與參與各轉換一次、未點擊不歸因、報表金額；ES 彙總與 MySQL 彙總一致（通道、業務日、日期範圍）；活動下線暫停任務；券到期掃描與核銷；mock 下單。

### M4 觸達基礎（2026-11-28）

- **模板**（RCH-001～003）：`{{變數}}` 解析與名稱驗證、各通道必填與字數（SMS 70、推播標題 50／內文 200、Email 主旨 100、站內信 50／1,000）、SMS 不能有標題、`link` 不能用 `{{trackingLink}}`；變數優先序「系統 > 事件 > 任務參數 > 用戶資料」，`trackingLink`＝模板連結（或任務參數 `link`）加 `mkt_msg={messageId}`；預覽回傳缺少的變數；被進行中任務使用的模板不可改、不可刪（`30004`）。
- **定時任務**（RCH-004、6.10）：草稿驗證（排程 ≥ 現在＋1 分鐘、有效期 1～7 天、轉換目標活動向 campaign 確認存在）；排程時向 audience 鎖定人群（STATIC 鎖快照、DYNAMIC 鎖版本，遠端呼叫在交易外）；狀態機單元測試。
- **排程與分片**（RCH-005、ADR-0003）：每 10 秒一輪（Redisson 鎖）：到期任務建立唯一的執行批次並轉為 RUNNING → DYNAMIC 人群建立一次性快照並等待完成 → 依快照游標每 500 人一片，分片列、outbox 事件與游標同一交易（中斷後從游標續做）→ 暫停後繼續時以分片的 `start_after` 從快照重建 → 分片全部完成時任務 COMPLETED 並釋放人群引用。
- **派發消費端**（RCH-006、6.15）：每人一則訊息（`B:{executionId}:{userId}`，`INSERT IGNORE`，依 dedup key 排序、死鎖重試）；有效期、聯絡資訊、模板變數依序檢查並記錄跳過原因；站內信寫入即送達（受 1,000/秒限流）；外部通道送出前條件認領（60 秒租約），重複投遞也只呼叫通道一次；每 50 則檢查任務狀態，暫停時分片標為 SUSPENDED。
- **通道、限流、重試**（RCH-007、008、6.18）：每個通道一個熔斷器；Redisson `RRateLimiter` 全叢集限流（設定可由 ADMIN 修改、立即套用）；400 直接失敗、429／5xx／逾時以 1／4／16 秒的定時訊息重試，超過 3 次失敗；熔斷或限流忙碌時延後且不計重試；每分鐘補償遺失的重試定時訊息。
- **回執與追蹤**（RCH-009、010、014）：`GID_REACH_RECEIPT` 依 `status_rank` 只進不退並補齊前面的時間；App 開啟／點擊只接受擁有者（否則 `30020`）並送出回執；站內信收件匣與已讀（＝開啟，可重複）。
- **暫停／繼續／取消**（RCH-013）：取消時批次把未送出的訊息標為 `SKIPPED(TASK_CANCELLED)`，執行批次 CANCELLED 並釋放人群。
- **報表與明細**（RCH-011、027）：報表由訊息彙總（以時間欄位計算「達到某狀態以上」）並快取 30 秒；明細查 `mkt_reach_record`（篩選任務、用戶、通道、狀態、跳過原因、時間，`search_after` 游標），ES 不可用時退回 MySQL。
- **`mkt_reach_record`**（RCH-026、029）：分片完成、重試結果、回執、已讀、取消時在同一交易寫 `MKT_REACH_RECORD_CHANGED`；`GID_REACH_ES_SYNC` 回讀 MySQL 寫入；可由管理 API 全量重建。
- **mock-service**：通道 API（延遲、失敗率、送達失敗率、QPS 上限、回執延遲皆可設定；同一 messageId 只受理一次；0～5 秒後送出回執）、通道設定與紀錄查詢（收件者遮罩）、聯絡資訊 API。
- **測試**：`mvn clean verify` 通過，共 293 個測試、0 失敗（common 55＋16、gateway 2、campaign 86＋37、audience 33＋31、reach 9＋15、mock 9），約 11 分鐘。
  - 單元：模板語法與通道規則、變數優先序與追蹤連結、任務驗證與狀態機、訊息狀態順序、退避、報表計算、通道限流設定。
  - 整合：1 萬人站內信（20 片）約 10 秒全部送達、任務完成並釋放人群、報表與收件匣、已讀冪等、ES 明細以游標分頁不重複；推播的無聯絡資訊、400 不重試、兩次 503 後成功（共 3 次呼叫）、重試用完失敗（共 4 次）；亂序回執（先點擊再送達）不倒退；**同一分片 5 個消費端同時處理，每個用戶只有一則訊息、通道只被呼叫一次、分片只計一次**；暫停後分片 SUSPENDED、繼續後其餘訊息各送一次；取消後沒有未處理的訊息；DYNAMIC 人群等待快照；各種驗證錯誤碼；`mkt_reach_record` 重複同步冪等、重建還原；mock 通道的冪等、拒絕、限流、失敗、回執與聯絡資訊。

### M3 補強：人群的 Elasticsearch 讀取模型（2026-11-28）

- **`mkt_user_profile`**（AUD-014）：mapping v1（`dynamic: strict`；屬性、`registerDate`、自訂標籤與近 90 天行為日為 nested）；文件由 MySQL 組成（`UserProfileDocuments`），`_id`＝userId，版本＝讀取時間。
- **同步**（ADR-0008）：用戶屬性事件、全量同步（每頁一個交易）、行為聚合、自訂標籤值寫入，都在同一交易內寫 outbox `MKT_AUDIENCE_PROFILE_CHANGED {userIds≤500}`；`GID_AUDIENCE_ES_SYNC` 回讀 MySQL 後 bulk 寫入。audience 啟用 outbox。
- **規則樹轉 ES 查詢**（AUD-015、ADR-0009）：`EsRuleQueryTranslator`（infrastructure）；屬性條件精確翻譯（有序 ENUM 換算成值集合、年齡換算生日區間、新客換算註冊時間＋訂單數、自訂標籤 nested、缺值不成立）；行為條件「至少一次」「沒有」精確，其餘寬鬆（一定是超集合）。
- **快照**（AUD-007）：PIT＋`search_after` 依 userId 取候選，以 MySQL 資料用同一個 `RuleEvaluator` 判斷；ES 不可用時清除已寫入成員並改為 MySQL 全量掃描。
- **人數預估**（AUD-009，改為 P0）：精確翻譯直接用 ES `_count`；否則候選 ≤ 1 萬全部判斷、超過則隨機抽 2,000；ES 不可用時退回 MySQL。回應改為 `{estimatedCount, exact, source, candidateCount, sampleSize, elapsedMs}`（取代 `sampled`）。
- **重建**（AUD-016）：`UserProfileRebuildSource`＋common 的重建框架與 `/api/v1/admin/es/**`；Flyway `V4` 建立 `es_rebuild_job`。
- **測試**：`mvn clean verify` 通過，共 272 個測試、0 失敗（common 55＋16、gateway 2、campaign 86＋37、audience 33＋31、reach 5、mock 7），約 9 分鐘。
- **測試基礎修正**：RocketMQ 測試容器在 broker 向 name server 註冊完成前就印出 `boot success`，偶爾造成建立 topic 失敗（campaign 的整合測試因此整批無法啟動）；`createTopic` 改為 30 秒內重試。
  - `EsRuleQueryIT`：240 位用戶涵蓋各種屬性、缺值、未來生日、2/29 生日、自訂標籤 5 種型別、窗口內外的行為；以真實 ES 驗證 39 條規則（每種運算子、巢狀 AND／OR）：候選一定包含 `RuleEvaluator` 判斷符合的人，精確翻譯時兩者完全相同，並驗證每條規則的 `exact` 標記。
  - `ProfileIndexSyncIT`：註冊事件、加購事件、標籤寫入都經 MQ 反映到 ES；同一通知送 3 次只有 1 份文件；較舊的讀取（較小版本）被拒絕；刪掉文件後以管理 API 重建，MySQL 的用戶全部回到新 index、別名切到帶時間戳的 index；非 ADMIN 403、別的 index 90012。
  - `SnapshotIT`：2 萬人快照改走 ES 候選，結果與獨立計算的期望名單相同，評估人數縮小到符合人數；預估 `exact = true`、`source = ES`；新增「ES 不可用」測試：快照與預估退回 MySQL，結果不變。

### M0 補強：Elasticsearch 基礎（2026-11-28）

- **docker-compose**：`elasticsearch:8.10.4`（與 Spring Boot 3.2 管理的 Java client 8.10.4 同版）單節點、本機關閉安全機制、heap 512 MB、關閉磁碟水位檢查；Kibana 以 `--profile kibana` 選擇性啟動；topic 初始化加入 `MKT_AUDIENCE_PROFILE_CHANGED`、`MKT_REACH_RECORD_CHANGED`；`.env.example` 加入 `MKT_ES_URIS`。
- **marketing-common `es` 套件**（PLT-013，`mkt.es.enabled=true` 才啟用）：`EsIndexDefinition`（讀 `resources/es/<alias>.json`，強制 `dynamic: strict`）、`EsIndexManager`（啟動時建立 `<alias>_v<N>`＋別名；mapping 升版時 `_reindex` 後原子切換別名；Redisson 鎖保證單一副本執行）、`EsDocumentWriter`（bulk、`external_gte` 版本、409 視為較舊資料略過、寫入別名與重建中的 index）、`EsRebuildService`（重建任務：`_rebuild` 別名雙寫、延遲後分頁讀 MySQL、原子切換、失敗時刪除目標）、`EsAdminController`（`/api/v1/admin/es/**`，ADMIN）、錯誤碼 90012～90014；ES 只納入 health、不納入 readiness。
- **測試**：`Containers.elasticsearch()`（tmpfs、512 MB）；`EsIndexManagerIT` 以真實 ES 驗證建立 index 與別名、strict mapping 拒絕未定義欄位、相同版本重寫冪等、較舊版本不覆蓋、mapping 升版 reindex 與切換、重建期間的併發寫入不遺失且舊資料被清除、同一 index 不能同時重建。
- `mvn clean verify` 通過，共 265 個測試、0 失敗（common 55＋16、gateway 2、campaign 86＋37、audience 33＋24、reach 5、mock 7）。

### Phase 1-2 設計更新（2026-11-28）

- 新增 `docs/design/06-es-index.md`：命名與別名、`dynamic: strict` mapping、共用元件（index 管理、bulk 寫入、重建）、同步流程、重建流程、查詢限制；`mkt_user_profile` 與 `mkt_reach_record` 的欄位、變更來源、規則樹轉查詢對照表、用法與降級。
- ADR-0008：ES 同步採「Outbox 通知（只帶 ID）＋消費端回讀 MySQL」，以讀取時間作為 external version 防止亂序覆蓋，重建期間透過 `_rebuild` 別名雙寫。
- ADR-0009：規則樹轉成 ES 候選查詢（超集合），成員資格仍由 `RuleEvaluator` 以 MySQL 資料判斷；說明哪些條件可精確翻譯。
- 01～05 與 README 同步更新：架構圖與職責、快照流程、新增 §3.9 同步與重建、一致性與降級、ES 指標、部署元件；ERD `es_rebuild_job`；API：預估回傳 `exact`／`source`、觸達明細與彙總查詢、ES 管理 API 與錯誤碼 90012～90014；MQ 新增 `MKT_AUDIENCE_PROFILE_CHANGED`、`MKT_REACH_RECORD_CHANGED` 與兩個同步消費群組；Redis 新增 ES 鎖。
- **自我檢查**：README §6 列出每個 P0 功能的設計位置，以腳本確認 PRD 的 72 個 P0 全部涵蓋。

### Phase 1-1 PRD v1.4（2026-11-28）

- 依 CLAUDE.md 6.7 加入 Elasticsearch：讀取模型規則（6.20）、以 ES 圈人與預估（6.9.7）、AUD-014～016、RCH-026～029、PLT-013、CMP-312（P1，延後）；AUD-009 人數預估改為 P0。
- 補上 ES 的效能目標、降級、一致性、保留期、風險（R10、R11）與待決問題（Q15、Q16），並全部採用目前假設。
- 新增 5.5：每個 P0／P1 功能的驗收條件（新版自我檢查要求）。
- **自我檢查**：第 4 節要求的 10 個章節齊全；101 項需求都有優先級；P0／P1 都有驗收條件（以腳本比對需求編號）。


### M3（2026-11-27）

- **標籤**（AUD-001）：Flyway `V3` seed 7 個內建屬性標籤與 5 個行為事件標籤；自訂標籤（`CUSTOM`）建立、修改（ENUM 選項只能新增，內建標籤只能改名稱與描述）、批次寫入值（每批 ≤ 1,000，型別檢查，`null` 刪除）。
- **規則樹**（AUD-004、ADR-0007）：domain 的 `RuleTreeCompiler`（一次回傳全部違規與節點路徑：標籤存在且啟用、運算子符合型別、值的型別與 ENUM 選項、深度 ≤ 5、條件 ≤ 30、近 N 天 1–90、`SUM` 只限 `ORDER_PAID`）與 `RuleEvaluator`（純 Java；動態判斷、快照、人數預估共用）。
- **人群與版本**（AUD-005、006）：建立產生 v1，改規則產生不可變的 vN+1；停用、啟用、刪除（被引用時 `20012`）、版本歷史、引用查詢；建立支援 `Idempotency-Key`；稽核記錄。
- **快照**（AUD-007）：非同步計算（每 5 秒；每頁 1,000 人、成員每批 500 筆、心跳與進度）；條件更新認領＋單一快照 Redisson 鎖，多副本不重複計算；中斷 5 分鐘自動重算；上限 200 萬人；游標分頁讀取成員；30 天後清除（被引用者保留）。
- **動態判斷**（AUD-008）：單人／批次（≤ 100）依版本或快照判斷，結果快取 60 秒，規則版本快取 1 小時；指標 `mkt_audience_match_seconds{mode}`、`mkt_audience_snapshot_seconds`。
- **人數預估**（AUD-009）：20 萬人以下全量計算，以上以 `MOD(user_id, k)` 抽樣約 2 萬人。
- **名單匯入**（AUD-010）：CSV（≤ 10 萬行）建立 STATIC 人群並直接完成快照。
- **用戶標籤查詢**（AUD-011）：所有屬性標籤值與近 30 天行為統計。
- **行為聚合**（AUD-003）：`GID_AUDIENCE_USER_EVENT`（`PAGE_VIEW`、`CART_ADD`、`LOGIN`、`ORDER_PAID`）與 `GID_AUDIENCE_PARTICIPATION` 依「用戶 × 事件 × 業務日」累計次數與金額，`mq_consume_record` 同交易保證冪等；`ORDER_PAID` 同時累計訂單數並清除門檻快取。
- **全量同步**（AUD-002）：管理 API 觸發、排程執行、每頁 500 人（mock `GET /internal/v1/users`）、游標續傳、失敗重試 3 次、一次只能有一個任務；以 `source_updated_at` 防止覆蓋較新的資料。
- **人群引用與活動串接**（CMP-203）：`/internal/v1/audiences/{id}/references` 鎖定（DYNAMIC 鎖版本、STATIC 鎖最新完成快照）與釋放；campaign 以 `FeignAudienceReferenceAdapter` 取代 M1 的佔位實作；eligibility 加上人群判斷。草稿刪除時也釋放引用。
- **reach 用的對內 API**：批次判斷、建立任務快照、快照狀態與成員分頁（M4 使用）。
- **mock-service**：`GET /internal/v1/users`（全量同步）、`POST /mock/v1/events`、`/mock/v1/events/batch`（行為事件，可指定過去時間）。
- **修正**：campaign 呼叫 audience 的 Feign 逾時設定以服務名稱為 key，實際上沒有生效（OpenFeign 以 `contextId` 查設定），改為 `audienceInternalClient`，並補上「audience 700ms 才回應必須 fail-closed」的測試（另一個 `fix:` commit）。
- **PRD v1.3**：規則樹深度含葉節點；屬性值缺漏時條件不成立。
- **測試**：`mvn clean verify` 通過，共 257 個測試、0 失敗（common 52＋11、gateway 2、campaign 86＋37、audience 33＋24、reach 5、mock 7），約 8 分鐘。
  - 單元：規則判斷（有序 ENUM、字串與清單、年齡與註冊日、台北業務日、新客、缺值、自訂標籤、行為視窗含今天、巢狀 AND／OR）、規則驗證（路徑、深度、條件數、運算子、型別、停用標籤）、人群版本、CSV 解析。
  - 整合：2 萬人快照與獨立計算的期望名單完全一致、游標分頁不重複、規則改版後舊快照不變、人數預估與快照一致、中斷重算、**4 個 worker 併發計算 3 個快照各只算一次**、行為事件冪等（重送不重算）與**同一用戶 300 個併發事件全部計入**、訂單數與新客失效、參與事件、動態判斷與 eligibility 人群門檻、規則快取、引用鎖定／釋放／刪除保護／停用、建立冪等、匯入、全量同步（分頁、失敗重試、不覆蓋較新資料、同時只有一個任務）、campaign 鎖定 STATIC／DYNAMIC 與錯誤對應、mock 用戶清單與行為事件。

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

- 無（全部 Milestone 完成）。

## 下一步

1. 在可用的 K8s 叢集（kind／minikube）實際部署 local overlay。
2. 批量觸達效能：在 I/O 正常的環境重測 10 萬人；若仍不足，改為每片一次批次取得頻控（Redis pipeline）與更大的批次寫入。

## 已知問題

- **本機 TLS**：這台機器的 JVM 無法驗證 Maven Central 的憑證（疑似防毒或代理程式攔截），以 `MAVEN_OPTS=-Djavax.net.ssl.trustStoreType=Windows-ROOT` 執行 Maven；本機設定，不寫進 repo。
- **本機 port 衝突**：原生 `redis-server` 佔用 `127.0.0.1:6379`，本機 `deploy/.env` 把 compose 的 Redis 改到 16379。
- **本機 Docker 磁碟 I/O 很慢**：compose 的 MySQL 初始化約 4–5 分鐘；測試容器用 tmpfs，不受影響。
- **行為資料保留 90 天**（PRD AUD-003）：90 天前的 `user_behavior_daily` 清除排程屬 P2，尚未實作；規則視窗最多 90 天，所以不影響判斷結果，只影響資料量。
- **快照計算目前單執行緒逐頁**：2 萬人約 2 秒（推估 10 萬人約 10 秒、200 萬人約 4 分鐘，符合 PRD 7.1）；正式的 10 萬人量測在 M7 壓測腳本。
- **全量同步不回補訂單數**：mock 的用戶清單沒有訂單資料，`total_order_count` 只來自 `ORDER_PAID` 事件。
- **延後結束時間後 Redis 更新失敗**：DB 已更新但 Redis `meta.endAt` 仍為舊值時，參與會在舊時間停止（只會提早、不會延後）；需由 ADMIN 執行手動預熱（`/preheat`）修正。之後可讓生命週期排程一併同步 `endAt`。
- **本地交易結果不明的極端情況**：Lua 逾時但其實稍後執行成功時，用戶會看到「系統忙碌」而參與仍落庫（ADR-0002 實作補充）。
- `RocketMqContainer` 讓 broker 宣告 Docker 主機位址；遠端 Docker（非本機）時 `mqadmin` 從容器內連回該位址可能失敗，CI 若使用遠端 Docker 需調整。
- **K8s 只在單節點的 Docker Desktop 驗證**：local overlay 已實際部署並執行 demo 與 10 萬人觸達；prod overlay（外部中介軟體、Ingress、ES 安全機制）只驗證到 `kubectl kustomize` 可產生。
- mock-service 採用簡化的套件結構（模擬元件，不套用四層架構）。
- **CMP-312 參與記錄索引**：P1，延後（PRD Q16）。
- **mock 通道的 QPS 計數在記憶體**：mock-service 為單一副本，所以以每秒固定視窗計數；`records` 只支援 `messageId` 篩選（通道請求不含 userId）。
- **批量觸達的餘裕**：10 萬則在 K8s 為 243 秒（目標 300 秒）；目前主要成本是 MySQL 批次寫入（每片平均約 7 秒，單節點 hostpath 磁碟）。在 docker-compose（主機只剩約 0.6 GB 記憶體）下為 315–333 秒（優化前）。
- **高負載時的「系統忙碌」**：本機同時執行 demo 與搶券時，Redis 指令超過 500 ms 逾時，部分參與回傳 11015（設計上的降級，可用同一個 Idempotency-Key 重試）；成功數仍恰好等於庫存。
- **其他服務的 MQ 消費執行緒**：reach 已依連線池限制各消費端執行緒；campaign、audience 仍為預設 20（目前負載下未觀察到連線不足），之後依壓測結果調整。
- **負載下的暫時性拒絕**：機器忙碌時參與可能回傳 11014（資格檢查逾時）或 11015（系統忙碌），屬設計上的降級，客戶端以同一個 Idempotency-Key 重試即可。
- **ES 讀取模型的短暫落後**：人群快照以 ES 候選＋MySQL 判斷，ES 尚未同步到最新行為時可能少算（設計上的最終一致，ADR-0009）；demo 會等 ES 預估穩定後再建快照。
- **暫停中的重試**：暫停期間到期的重試會留在 PENDING，由每分鐘的補償任務在任務恢復後送出（最多延遲約 3 分鐘）。
- **事件任務的啟用任務快取**：各副本快取 ACTIVE 事件任務 10 秒，其他副本的狀態變更最多延遲 10 秒生效（暫停後最多 10 秒內其他副本仍可能觸發券到期或註冊訊息；加購檢查到期時會重新讀取任務狀態）。
- **頻控與實際送出不是同一個交易**：計數成功後若程序崩潰、訊息未送出，該次計數不會回補（偏向少送，不會超發）。
- **USER_REGISTERED 歡迎訊息**（P1）已實作但只有基本驗證，沒有獨立的整合測試。
- **營運後台的範圍**（PLT-014）：簡易後台，不依角色隱藏按鈕（權限不足時顯示服務回傳的 403）、沒有前端單元測試工具（以 Gateway 整合測試確認模組可載入，畫面行為以本機瀏覽器實測）；非 local 環境沒有開發用 token API，只能貼上 token，用戶模擬頁的 mock 功能也只在 local 有路由。
- **本機記憶體不足時的 DB 逾時**：2026-11-30 實測時主機只剩約 0.9 GB 可用記憶體，MySQL 偶爾 4 秒以上才回應，部分管理 API 回傳 500（SQL 5 秒逾時）、參與回傳 11014；後台會顯示錯誤並可重試，重新整理即恢復。與後台無關，屬本機資源問題（同「批量觸達的餘裕」）。
