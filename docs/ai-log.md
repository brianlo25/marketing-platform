# AI 協作記錄

記錄每次與 AI 協作的重點：關鍵指令、決策、修正。

---

## 2026-11-27 — Phase 1-1：PRD 初稿

**指令**：「請依據 CLAUDE.md 幫我開發系統」

**AI 的處理**

- 依 CLAUDE.md 第 2 節的 Gate 規則，先從 Phase 1-1 開始，只產出 `docs/PRD.md`，完成後停下等待審閱，不直接進入設計或實作。
- 檢查專案現況：只有 Spring Initializr 單模組骨架（Spring Boot 4.2.0），與規定的技術棧不符，記錄為已知問題，M0 處理。

**PRD 的主要決策（都標註為【假設】，待確認）**

- 優先級定義：P0 必做、P1 應做（可延後但要記錄）、P2 只保留擴充點。
- 活動狀態機：庫存搶完不改變狀態；參與時以開始／結束時間精確判斷，不依賴排程切換的時機。
- 抽獎：抽中的獎品沒有庫存時視為未中獎，不重抽；未中獎也計入次數。
- 預算：發放即占用；百分比券以折抵上限計算成本。
- 人群門檻：audience-service 不可用時 fail-closed。
- 人群版本：活動在提交審核時鎖定版本或快照；定時任務在排程時鎖定版本。
- 頻控：全域 3 則／日（不含站內信），各通道另有上限；被擋下的訊息不補發；最終失敗會回補計數。
- 勿擾：22:00–08:00，只限 Push 與 SMS；預設延後並隨機分散 0–30 分鐘；勿擾檢查放在頻控之前。
- 歸因：最終點擊、72 小時窗口。
- 效能目標分「生產」與「本機驗收」兩欄，避免本機資源無法達成生產數字。

**待使用者確認**：PRD 第 10.2 節 Q1–Q14。

---

## 2026-11-27 — Phase 1-2：設計初稿

**指令**：「PRD.md可以，進入下一階段」

**AI 的處理**

- PRD 改為 v1.0（已確認），第 10.2 節 Q1–Q14 全部採用目前假設。
- 撰寫 `docs/design/` 5 份文件與 ADR 0001–0007，完成後停在設計 Gate。

**主要設計決策**

- **防超賣核心（ADR-0002）**：參與流程用 RocketMQ 交易訊息，Lua 扣減作為本地交易，broker 回查 Redis 扣減流水。原本考慮「先扣減再送 MQ、失敗回補」，但發現 MQ 逾時其實已送達時，回補會造成超賣，因此放棄。
- **DB→事件（ADR-0001）**：一律用 Outbox；relay 以條件更新取得租約，送 MQ 時不持有 DB 交易（初稿曾寫 `FOR UPDATE SKIP LOCKED`，因為違反「交易內不得發 MQ」而修正）。
- **排程（ADR-0003）**：任務級用任務表＋掃描；勿擾延後、重試、加購檢查用 RocketMQ 5 定時訊息，另以掃描補償。
- **DLQ（ADR-0005）**：應用層 `mq_dead_letter` 表，原生 `%DLQ%` topic 預設不可讀、查詢不便。
- **人群（ADR-0007）**：規則樹只有一份 Java 實作，快照與動態判斷共用，不把規則轉成 SQL。
- 每個 Consumer Group 只訂閱一個 Topic；交易／定時／一般訊息分開不同 topic。
- Redis 同一 Lua 會碰到的 key 用 `{campaignId}` hash tag。

**待使用者確認**：設計 README 第 3 節 C1–C9（PRD 釐清）、ADR-0006 新增 JWT 相關依賴。

---

## 2026-11-27 — 設計確認、M0 專案骨架

**指令**：「C1–C9 和 ADR-0006 都同意，進入 M0」

**AI 的處理**

- PRD 升為 v1.1，寫回 C1–C9；ADR 0001–0007 改為「已接受」。
- 建立 Maven 多模組骨架、common、api、5 個服務、docker-compose、Flyway V1、Actuator probes、統一回應與例外；`mvn clean verify` 通過（30 單元＋25 整合測試）。

**過程中的問題與修正**

- **JVM 無法驗證 Maven Central 憑證**：重試無效（只有已快取的 artifact 看起來正常）。判斷是本機 TLS 攔截，改用 Windows 憑證庫（`MAVEN_OPTS`），不寫進 repo。
- **Docker 未啟動**：啟動 Docker Desktop。
- **`@SpringBootTest` 預設關閉 metrics 與 tracing**：測試加上 `@AutoConfigureObservability`，才能驗證 Prometheus 與 traceId。
- **MySQL 測試容器啟動逾時**：本機 Docker 磁碟 I/O 很慢（初始化 > 4 分鐘），資料目錄改用 tmpfs（約 15 秒）。
- **服務啟動死結**：thread dump 顯示 worker 租約在 bean 建立期間連 Redis，Lettuce 的延遲指標在 netty 執行緒上延遲查找 tracing bean，雙方搶 singleton 鎖。改為 `SmartLifecycle` 在 singleton 建立完成後取得租約，並記入 ADR-0004。
- **mock-service（無 Redis）啟動失敗**：`ObjectProvider<StringRedisTemplate>` 的泛型在沒有 Redis 時無法解析；改為每種 worker ID 策略各自一個條件化設定類別，並加上 `FilteredClassLoader` 測試。
- **回應多出 `success` 欄位**：record 的 `isSuccess()` 被序列化，加上 `@JsonIgnore` 與測試，維持 `{code, message, data, traceId}` 契約。
- **本機 6379 被原生 Redis 佔用**：不動使用者的程式，改用 compose 的 port 變數。

---

## 2026-11-27 — M1 活動管理、狀態機、審核、預熱

**指令**：「好，分開 commit，然後進入 M1，人群用 stub」；中途：「里程碑通過驗證，完成定義後，commit 後直接往下推進」（之後的里程碑完成 DoD 即 commit 並繼續，不再停在 Gate）

**AI 的處理**

- 先把 Phase 1 文件與 M0 分成兩個 commit。
- common 新增：管理端身分 header＋`@RequireRole`（`/api/v1/admin/**` 一律要求身分）、`MqEnvelope`、Outbox writer／relay、`audit_log` 寫入與查詢 API、管理端建立類 API 冪等、Redisson `JobLock`、RocketMQ 測試容器。
- campaign：純 Java 的 domain（狀態機、聚合、提交驗證、預算成本）、MyBatis 持久層（V2 migration）、Redis 預熱（Lua）、生命週期排程、管理端與內部 API。
- 人群鎖定依指示用 stub：正式環境佔位實作回 `10010`，測試以 `@Primary` stub 替換。

**決策**

- **草稿可不完整**：PRD US-01「提交時檢查必填欄位」，所以草稿只要求 `name`、`playType`，相關欄位在 DB 允許 NULL。
- **Redisson 只用 client**：`redisson-spring-boot-starter` 會用自己的 connection factory 取代 Lettuce，改由 common 從 `RedisConnectionDetails` 建 client。
- **common 的 mapper 不用 scanner 註冊**：用 `@MapperScan` 會讓服務自己的 `@Mapper` 自動掃描失效，改為 `ConfigurationCustomizer` 直接解析 `mapper/common/*.xml`。
- **`MqEnvelope` 放 common**：Outbox writer 需要它，而 api 依賴 common（反向不行）；04-mq 已同步。
- **預熱狀態不遞增 version**：避免排程寫入與營運的樂觀鎖衝突；`updateLifecycle` 也不再寫預熱欄位，避免舊物件覆蓋。
- **只禁止自己核准**：PRD CMP-005 只限制核准，初稿也禁止自己駁回，已移除以免擴充範圍。
- **測試不改時鐘**：worker 租約以注入的 `Clock` 判斷是否過期，偏移時鐘會讓 ID 產生器拒絕服務；改用幾秒後結束的活動＋Awaitility。

**過程中的問題與修正**

- Bash heredoc 遇到部分 Java 內容會整段解析失敗（未寫入任何檔案），改用檔案寫入工具。
- RocketMQ 沒有官方 Testcontainers 模組：自建單一容器（namesrv＋broker），broker 監聽與主機相同的固定 port 並宣告 `127.0.0.1`，store 放 tmpfs；一次就通過。

---

## 2026-11-27 — M2 參與、扣庫存、冪等、防刷、落庫、對帳、發獎

**指令**：延續「完成定義後 commit 並直接往下推進」。

**AI 的處理**

- common：用戶身分 header（`UserPrincipal`）、MQ 消費基底類別（信封解析、trace 還原、重試、應用層 DLQ）、DLQ 管理 API（查詢、重送、忽略、Outbox `FAILED` 重送）。
- campaign：玩法策略（領券、抽獎）、`participate.lua`／`revert.lua`／`increase-stock.lua`／`extend.lua`、RocketMQ 交易訊息、落庫與發獎消費者、券包、黑名單、用戶級限流、參與冪等、互斥群組、對帳（排程、活動結束、手動）、追加庫存、延後結束、系統參數 API、券到期排程；門檻判斷透過 Feign＋熔斷呼叫 audience（fail-closed）。
- mock-service：資料庫、會員產生與修改，送出 `USER_REGISTERED`／`USER_PROFILE_UPDATED`。
- audience-service：`user_profile` 副本（依事件時間防亂序）、`/internal/v1/eligibility/check`（等級、新客；Redis 快取 60 秒）。

**決策**

- **里程碑調整（PRD v1.2）**：M2 的等級／新客門檻依賴 audience 的用戶屬性，所以把 AUD-002 的事件同步提前到 M2；人群門檻仍在 M3。
- **交易訊息的內容**：half message 在 Lua 之前送出，無法帶 `seq` 與抽獎降級結果；改為訊息帶「參與請求」，最終結果以 Lua 原子寫入的流水為準（ADR-0002 實作補充、04-mq 同步）。
- **重建預熱不會超賣**：Redis 遺失時，預熱以「總庫存 − DB 已發」重建，並先載入用戶計數再寫 meta，重建完成前參與一律回 11001。
- **追加庫存先改 Redis 再改 DB**：DB 失敗時撤回；若撤回也失敗，對帳會把 Redis 調回。反過來做，增加的庫存會卡成「少賣」（對帳不會調高 Redis）。
- **冪等「處理中」只保留 30 秒**：避免當機後同一個 key 卡住 24 小時。
- **門檻判斷整合測試**：用 JDK 內建 HttpServer 模擬 audience 端點，讓 Feign、timeout、熔斷與 fail-closed 走真實路徑。

**過程中的問題與修正**

- 抽獎測試同一用戶 1 秒內連發 3 次，被每秒 2 次的用戶級限流擋下（正確行為），測試改為跨秒送出。
- 對帳「補回用戶計數」在 user-total key 不存在時不會寫入，導致修正失效；改為建立 key 並沿用 meta 的到期時間。
- Bash heredoc 仍會整段解析失敗，Java 檔一律改用檔案寫入工具。

---

## 2026-11-27 — M3 人群：標籤、規則樹、快照、動態判斷、版本化

**指令**：「重跑完整建置，通過就 commit 並進入 M3，之後用中文幫我解釋事情」；工作中追加「之後只要完成定義的驗證完成，就一路完成到底」。

**AI 的處理**

- 上一次完整建置被系統因記憶體不足中止；先暫停本機 docker-compose（測試用 Testcontainers，不需要它）騰出記憶體再重跑，通過後 commit M2。
- audience：標籤（內建 seed＋自訂＋值寫入）、規則樹編譯與判斷（domain 純 Java）、人群 CRUD 與不可變版本、非同步快照、動態判斷與快取、人數預估、CSV 匯入、用戶標籤查詢、行為日聚合（含參與事件）、全量同步、人群引用 API、eligibility 人群判斷、快照清除排程。
- campaign：Feign 人群引用 adapter（取代佔位實作）、草稿刪除時釋放引用。
- mock：用戶清單（全量同步用）與行為事件 API。

**決策**

- **規則判斷只有一份**（ADR-0007）：動態判斷、快照、人數預估都走 `RuleEvaluator`，測試直接比對三者結果一致。
- **缺值不成立**：屬性沒有值時，`NE`、`NOT_IN` 也不成立（與 SQL 的 NULL 語意一致，避免「沒填城市的人都算不是台北人」）；寫進 PRD v1.3。
- **活動提交時人群不可用**：audience 明確拒絕（停用、沒有快照）回 `10004` 並指出 `eligibility.audienceId`，營運可以修正；audience 連不上才回 `10010`（可重試）。業務拒絕不計入熔斷失敗。
- **快照併發**：條件更新認領＋單一快照的 Redisson 鎖；過期重置後舊 worker 的 `complete` 會因狀態不符而失敗，不會覆蓋新結果。
- **`user_sync_job.cursor` 改名 `cursor_id`**：`CURSOR` 是 MySQL 保留字；ERD 已同步。

**過程中的問題與修正**

- **M2 的潛在 bug**：campaign 呼叫 audience 的 Feign 逾時（200／300ms）以服務名稱為設定 key，但 OpenFeign 4 以 `contextId` 查設定，所以從未生效，實際上只靠熔斷器的 1 秒 TimeLimiter。先寫「audience 700ms 才回應必須 fail-closed」的測試確認失敗，再改設定 key，單獨以 `fix:` commit。測試 stub（JDK HttpServer）預設單執行緒，慢回應會拖住下一個請求，改用 thread pool。
- **規則快取讀不回來**：快取 JSON 裡的 epoch 毫秒是 `Long`，被平台的 Jackson 模組寫成字串，讀取時轉型失敗並默默改查 DB（結果正確但快取無效）。從測試 log 的 `ClassCastException` 發現，改存 ISO 字串，並加上「loader 不得被呼叫」的回歸測試。
- Java 17 沒有 pattern matching `switch`，規則判斷改用 `instanceof`。
- 測試把 long 的人數預估當數字讀，但平台約定 long 輸出為字串；修正測試讀法。

---

## 2026-11-28 — 加入 Elasticsearch，從 Phase 1 重新執行

**指令**：「新增新的技術棧，請重新閱讀 CLAUDE.md，從初始階段開始跑，直到完成」。CLAUDE.md 加入 Elasticsearch 8.x（6.7）、各階段改為自我檢查後直接進行、M3～M5 加入 ES 項目，DoD 加上 ES 測試。

**假設**

- 「從初始階段開始」解讀為依 Phase 1-1 → 1-2 → M0 … M8 的順序重新走一遍，把已完成且測試通過的成果當作起點修訂，而不是刪除重寫；這樣每個階段都會重新通過新版的自我檢查，也不會丟掉已驗證的程式。
- M4 已寫的部分草稿先移出版控（保留在本機暫存區），等重跑到 M4 再放回，避免混進前面階段的 commit。

**決策**

- ES 只是讀取模型：動態判斷、參與門檻、頻控等強一致判斷不使用 ES；快照與預估以 ES 縮小候選範圍，再用同一份 `RuleEvaluator` 精確判斷，所以結果與動態判斷一致（PRD 6.9.7）。
- 行為條件的次數、金額門檻無法在 ES 查詢中精確計算，轉成「寬鬆條件」：候選名單一定包含所有真正符合的人。
- campaign 的參與記錄索引列為 P1 延後：MySQL 索引已滿足目前的查詢。
- PRD 補上每項功能的驗收條件（新版 Phase 1-1 的自我檢查要求）。

**M0、M3 補強的過程**

- ES 映像使用 8.10.4，與 Spring Boot 3.2.12 管理的 Java client 同版；本機已有 8.11.4，但同版較不會遇到 API 差異。
- ES 8 預設禁止以萬用字元刪除 index（`action.destructive_requires_name`），測試改為逐一刪除；Docker Desktop 磁碟常接近滿，ES 會把 index 設成唯讀，本機與測試都關閉磁碟水位檢查。
- 共用的 rebuild 執行緒原本註冊成 `ExecutorService` bean，這會讓 Spring Boot 不再建立預設的 `applicationTaskExecutor`；改為由 `EsRebuildService` 自己持有。
- ES 只納入 health、不納入 readiness：ES 不可用時有降級，不應讓服務被摘除。
- 有序 ENUM 原本設計成在文件存 rank 欄位；實作時改為依標籤的選項順序換算成值集合查 `terms`，不用多存欄位，自訂的有序 ENUM 也適用（設計文件已更新）。
- 預估在候選 ≤ 1 萬時改為全部精確判斷，避免中等規模的規則也只得到抽樣估計（PRD 6.9.7、設計文件已更新）。
- 測試資料的行為日主鍵原本以 XOR 產生，相鄰用戶會撞號；新的規則測試改用自己的遞增 id，不修改共用的 helper（其他測試不受影響）。
- 平台約定 long 以字串輸出，重建任務的 `processed`、index 的 `documents` 在測試中以字串讀取。

---

## 2026-11-28 — M4 觸達基礎

**決策**

- 分片在建立後才把用戶清單交給 MQ（outbox），不另外存表；暫停後要重送時，以分片記錄的快照游標（`start_after`，新增欄位）從快照重建，不依賴 outbox 的保留期。
- 送出前的「認領」：重複投遞的分片會同時被多個消費端處理，`uk_dedup_key` 只能防止重複建立訊息，不能防止重複呼叫通道；以 `next_retry_at` 作為 60 秒租約的條件更新，只有一個消費端能送出，崩潰時租約過期後由補償任務接手。
- 站內信寫入即送達，所以在插入前一次取得整片的限流許可，不逐則呼叫 Redis。
- 執行批次的 `shard_done` 由消費端以 `+1` 累加，批次的其他欄位以版本號更新，兩者分開，避免派發中的樂觀鎖衝突。
- 新增錯誤碼 30005（模板內容不合法）、30016（人群不能使用）、30040（依賴服務不可用），已寫入 API 文件。

**過程中的問題與修正**

- 同一分片併發插入時 MySQL 發生死鎖（唯一索引的 gap lock）；改為依 dedup key 排序插入並重試。
- 測試中固定挑第 N 位用戶做回執，碰巧是被模擬為無效推播 token 的用戶（id % 97 == 0），訊息早已失敗；改為挑實際已送出的訊息。
- 測試 helper 對 GET 帶了 body，被 HTTP client 拒絕。
- infrastructure 的啟動元件依賴 application 層違反分層，改放到 interfaces 並在 port 增加 `initialize`。

---

## 2026-11-28 — M5 進階觸達

**決策**

- 發送流程集中在 `SendService`：認領 → 有效期 → 訂閱與同意 → 聯絡資訊 → 勿擾 → 頻控 → 通道限流 → 呼叫通道；批量、重試、延後、事件觸發共用，規則只寫一次。批量時整片共用一份設定與取消訂閱清單（`SendContext`），不逐人查 DB。
- 頻控在勿擾之後才計數：延後的訊息到真正送出時才佔用額度，避免夜間延後的訊息把隔天的額度先用掉；最終失敗時依當時記錄的業務日回補。
- 事件任務的人群過濾用 audience 的 match API（同步、有逾時與熔斷），不在 reach 保存人群成員；冷卻期與加購等待標記放 Redis，都有 TTL。
- 成效彙總的 MySQL 降級只允許指定單一任務，避免 ES 故障時跨任務的大範圍彙總壓垮 DB。
- 彙總每組加上比率（與任務報表同一定義），符合 PRD RCH-028「數與比率」；設定 API 的頻控格式改為 `{global, channels}`，設計文件已同步。

**過程中的問題與修正**

- 同一張券的兩則到期事件併發處理時，第二則在第一則寫入訊息前碰到冷卻期，以同一個 dedup key 寫入 `SKIPPED(DUPLICATE)`，反而讓真正的提醒被丟掉；改為冷卻期記錄開啟它的 dedup key，同一事件的副本視為同一次觸發。
- 測試預設的勿擾時段（22:00–08:00）會讓既有的推播測試在晚上執行時全部被延後；既有整合測試在開始前關閉勿擾，勿擾另有專屬測試。
- 加購測試原本在等待中的檢查尚未結束時送出第二次加購，依設計不會再排檢查，測試永遠等不到；調整測試的事件順序，不改變規則。
- mock 的訂單 mapper 原本用註解寫 SQL，改回 XML（CLAUDE.md 規範）。

---

## 2026-11-28 — M6 Gateway

**決策**

- JWT 只用 `spring-security-oauth2-jose` 的 Nimbus decoder，不用 resource server starter（不需要 Spring Security 的 filter chain）；ADR-0006 已補充。
- 驗證與身分 header 放在 `WebFilter`（路由比對之前），所以 `/internal/**` 與沒有 token 的請求不會進到路由；限流分成驗證前（IP）與驗證後（用戶／管理者）兩個 filter。
- 限流不用 Spring Cloud Gateway 內建的 `RedisRateLimiter`：它的 key 格式無法符合 `mkt:` 前綴規範，且一條路由只能有一個維度；改為每秒固定視窗的 Lua 計數，設計文件已更新。
- 限流數字除了 PRD 的「每 IP 20／秒」外都是假設，記錄在 PRD Q17。
- 本機的 `deploy/.env`（git 忽略）自動產生隨機的 JWT 金鑰；程式與 yml 都沒有預設值，缺少時無法啟動。

**過程中的問題與修正**

- 自訂的限流 bean 取名 `redisRateLimiter`，與 Spring Cloud Gateway 自動設定的 bean 同名，啟動失敗；改名為 `marketingRateLimiter`。

---

## 2026-11-28 — M7 可觀測性、K8s、壓測腳本

**決策**（ADR-0010）

- 映像使用一份共用的 Dockerfile，而不是 Jib：只依賴 Docker，避開本機 TLS 攔截造成的 plugin／base image 下載問題。
- Spring Cloud Kubernetes 只在 `kubernetes` profile 啟用；叢集內的 `MKT_*_URL` 改為 Service DNS，因為 Gateway 的 reactive discovery 會合併所有來源，若保留 `localhost` 會被路由到錯誤位址。
- log 不改 JSON（需要新依賴，Spring Boot 3.2 沒有內建）；traceId 已在每行 log 與回應中。
- 壓測與 demo 腳本使用 Python 標準函式庫，不需要安裝 k6 等工具；搶券壓測預設直接打 campaign-service（帶 Gateway 會注入的 header），否則測到的是 Gateway 每 IP 20／秒的限流。

**過程中的問題與修正**

- Kustomize 不允許讀取 kustomization 目錄之外的檔案，local overlay 無法直接引用 docker-compose 的初始化腳本；把腳本移到 `deploy/init/` 並在該目錄放一個只產生 ConfigMap 的 kustomization，兩邊共用同一份（第一次放在 `deploy/` 會形成包含自己的循環）。
- 容器使用唯讀根目錄時，RocketMQ client 會在 `user.home` 寫 log；設定 `user.home=/tmp`（emptyDir）。
- 本機沒有可用的 K8s 叢集，部署只驗證到 manifests 產生與映像建置（已知問題）。

---

## 2026-11-28 — M8 README、demo 與本機完整環境實測

**決策**

- 在本機實際啟動 docker-compose＋5 個服務執行 demo 與兩個壓測，而不是只寫腳本：整合測試各自隔離（排程關閉、遠端服務以 stub 取代），無法發現跨服務與部署設定的問題。
- App 端的開啟／點擊改為同步套用（同一服務的資料，一次條件更新），而非 MQ：轉換歸因依賴「點擊先於參與」的順序，非同步時無法保證。
- 10 萬人批量觸達略超過本機 5 分鐘目標，如實記錄為已知問題（含量測數字與可能原因），不為了達標而放寬 PRD 或測試。

**過程中的問題與修正**（詳見 progress M8）

- 整合測試全部通過，但完整環境一啟動就失敗：`@Scheduled` 的 `10s` 格式（Spring 6.1 不支援）、排程器 bean 名稱衝突。原因是測試關閉了排程；新增以真實排程設定啟動排程類別的測試，修正前確認測試會失敗。
- RocketMQ 第一個 topic 遺失、點擊與參與的順序競爭、消費端耗盡連線池、匯入逾時、本機 MySQL fsync、腳本的 TLS context 與型別問題，都在實際執行中發現並修正。
- 最後一次全量建置時 `ScheduledReachIT` 偶發失敗：測試以固定位置挑選「先失敗兩次再成功」的用戶，但隨機 id 有機會剛好是 stub 視為無效推播 token（id % 97 == 0，回 400 不重試）的用戶；改為只從一般用戶中挑選。M4 時曾在回執測試遇到同一類問題，這次是同一個 stub 規則的另一處。
- 以使用者要求在 Docker Desktop K8s 實際部署：清除其他 namespace 由使用者決定並授權；部署與 10 萬人量測中又找到 9 個問題（見 progress「M8 後續」）。過程中曾兩次把單一節點的記憶體撐滿（HPA 擴充），API server 與 Docker 失去回應，需使用者重啟 Docker Desktop；之後先調降 local overlay 的資源再量測。
- 10 萬人觸達的瓶頸原本推測是機器資源；加上分片階段計時後才確認主要是限流等待太短造成的 MQ 重試，頻控的 Redis 往返反而不是瓶頸。先量測再優化。
- 曾因 Bash heredoc 把 `\n` 轉成實際換行，兩次修改腳本失敗；改用 Write 工具寫出修改腳本再執行。


---

## 2026-11-30 — 簡易營運後台（PLT-014，ADR-0011）

**決策**

- 使用者詢問「是不是沒有產生前端頁面」：確認是 PRD v1.4 範圍外第 4 條刻意排除，說明現有替代（Swagger UI、Kibana、demo 腳本）並提出兩個方案；使用者選擇「簡易營運後台」。
- 依 CLAUDE.md「不得引入第 3 節以外的重量級依賴」，選擇原生 HTML／CSS／ES modules，放在 Gateway 的靜態資源，而不是 React／Vue＋npm 或獨立的 Nginx 服務；先寫 ADR-0011，再修改 PRD（v1.5：新增 PLT-014、修改範圍外第 4 條）。
- 與 API 同源，不需要 CORS；頁面不需要 token，所有 API 呼叫照常經過 Gateway 鑑權與服務端角色檢查。為了降低 token 放在 `sessionStorage` 的風險，所有 DOM 以 `textContent` 建立，並加上不允許 inline script 的 CSP。
- 活動禁止自審，因此後台支援同時保留多個管理身分並切換；「用戶模擬」頁讓 demo 的 App 端步驟（開啟／點擊、參與、用券下單）也能在畫面上完成。

**過程中的問題與修正**

- 寫頁面前先逐一讀各服務的 DTO 與 controller，確認回應欄位（例：建立人群回傳 `{audience, ruleTree…}`、`PreheatStatus` 是 `NONE／DONE／FAILED`、行為條件的可用運算子來自 `GET /tags` 的 `operators`），避免照設計文件猜欄位。
- 沒有前端測試工具：在 scratchpad 以 Node 載入每個模組（只用來檢查語法與 import 名稱，不是專案依賴），找到一個多餘的右括號；Gateway 整合測試則走訪 `app.js` 的 import 關係，確認每個模組都能由 Gateway 取得。
- 第一次整合測試假設 `.js` 的 Content-Type 是 `text/javascript`，實際是 `application/javascript`（瀏覽器都接受）；改為只檢查是 JavaScript 類型，不弱化「檔案必須存在」的檢查。
- 一開始把共用的非同步載入元件命名為 `async`，雖然語法合法，但 `async(() => …)` 容易和 async arrow 混淆，改名為 `lazy`。
- 瀏覽器擴充功能未連線，改以 headless Chrome＋自寫的 DevTools protocol 腳本（Python 標準函式庫，放在 scratchpad）只操作畫面跑完 PRD 4.4。第一次執行就抓到 CSP 擋下 inline style（`setAttribute('style')`），Gateway 整合測試無法發現這類問題；修正方式是改用 CSSOM，而不是放寬 CSP。
- 測試腳本本身也出過錯：CDP 回傳的 DOM 節點序列化成 `{}`，在 Python 為假值，讓「modal 沒有開啟」看起來像後台的問題；先單獨重現（modal 確實開啟）再修正腳本，沒有去改後台程式。另外按鈕在請求進行中會停用、重新整理會先清空列表，腳本改為等待按鈕可用、先檢查再重新整理。
- 實測時本機記憶體只剩約 0.9 GB，MySQL 偶爾逾時，使參與回傳 11014、部分管理 API 回 500；確認是環境問題（小表的查詢也逾時）後，腳本依 API 規範以同一個 Idempotency-Key 重試，並記錄為已知問題。
- 全量 `mvn clean verify` 第一次因系統記憶體不足被中止（外層 shell 被終止，但 Maven 程序仍在執行並完成），結果 reach 的 `ScheduledReachIT` 一個測試失敗。這次沒有改到 reach-service；讀程式確認是測試的時序假設（站內信寫入即 DELIVERED、分片之後才標記完成），改為等待排程完成任務，保留原本全部斷言，沒有弱化測試。

## 2026-11-30 — ADR 實作對照表

- 使用者要求整理每份 ADR 的實作位置（class 與行號）。以腳本列出宣告行號，逐一對照 ADR 的「決定」，並寫程式檢查每個連結的檔案存在、指向的行內容正確；檢查找到兩個錯誤行號並修正。
- 整理時發現 ADR-0005 第 4 點（原生 `%DLQ%` 運維說明）沒有做到，以及 ADR-0008 的等待時間與實作不同；先回報使用者，確認後才補文件，沒有自行修改。
- 我先前在 ai-log 寫「原生 `%DLQ%` 預設不可讀」，使用者理解成無法查看。在本機 broker 建立 perm=2 的測試 topic 實測：可以 `queryMsgByKey`／`queryMsgById` 查看，不能消費；改為 perm=6 後可消費。測試 topic 已刪除。「不可讀」是 RocketMQ 權限用語，指不能被消費，寫給人看的文件要說清楚。

## 2026-11-30 — Snowflake 租約在 Redis 恢復後自動取回

- 使用者問 Redis 掛掉會不會產生重複 ID。讀程式後回答：單純斷線不會（40 秒停用 < 60 秒 TTL）；Redis 遺失資料時有最多 20 秒的重疊窗口；另外發現斷線超過 60 秒後所有實例會永久停用、不會自動恢復。使用者選擇先修後者。
- 續約腳本改為原子分辨三種情況，key 不存在時在同一個腳本內 `SET NX` 取回。沒有擴大範圍：「key 被別人持有」維持永久停用，資料遺失的重疊窗口也沒有處理，兩者記在 ADR-0004 的限制。
- 新測試先在修正前的實作上執行，確認會失敗（2 個失敗，防護性的第三個在兩種實作都通過），再還原修正。

## 2026-11-30 — Snowflake worker ID 改用資料庫租約（ADR-0012）

- 使用者問「如果不能重複，選 E（DB 表）是否較好」。比較後的結論是：E 的持久性較好（InnoDB 提交即持久，Redis 為每秒 fsync 與非同步複製），而且 ID 本來就要寫進 MySQL，不多一個失敗點；ADR-0004 當初以「較重」排除 E 的理由不夠充分。也說明兩者都無法消除程序長時間停頓的風險（Snowflake 無法做 fencing）。使用者決定改用 E。
- 把租約生命週期抽成與儲存無關的 `LeaseWorkerIdProvider`，沿用剛修好的「取回」語意；儲存改為 MySQL 的單列條件語句（`INSERT IGNORE`、條件 `UPDATE`），依賴 Connector/J 預設的 found-rows 計數，在 mapper XML 註明。
- 租約表的主鍵是 worker ID，不是 Snowflake：用 Snowflake 分配 Snowflake 自己的 worker ID 是循環依賴，例外記在 ADR-0012 與 ERD。
- 整合測試直接讀服務的 migration 建表，並檢查三個服務的 migration 內容相同，避免測試用的 DDL 與實際部署的不一致。

## 2026-11-30 — 快照清理死結（全量建置時發現）

- ADR-0012 的全量建置中，audience 的 `SnapshotIT` 出現 MySQL 死結。先確認與這次的修改無關（快照認領與 worker ID 租約不同表），再分析：範圍 UPDATE（先鎖狀態索引）與依主鍵的 UPDATE（先鎖資料列）加鎖順序相反。沒有用「重跑一次通常會過」帶過，因為正式環境的多副本排程也會遇到。
- 第一版壓力測試在舊程式上沒有重現：表裡只有待認領的資料時 MySQL 選擇全表掃描（依主鍵加鎖），不會死結。加入大量已完成的快照讓狀態索引具篩選性、並讓認領持續循環後，舊程式穩定出現死結，修正後通過。先確認測試能重現問題，才相信它驗證得了修正。
- 與 ADR-0012 分成兩個 commit，各自可以審查。

## 2026-11-30 — 評估 worker ID 租約的兩個限制，並修正「被接手後永久停用」

- 使用者問兩個限制的機率與影響。重新讀 `nextId()` 後發現「停頓後產生重複 ID」只在停頓剛好落在檢查租約與讀時間戳記之間才可能發生，比先前描述的低很多，建議接受。
- 「被接手後永久停用」的影響則比先前說的大：readiness 只移走 HTTP 流量，MQ 消費與排程仍會執行並失敗，DLQ 表寫入也需要新 ID。先前只說「要重啟才恢復」是低估，已向使用者更正。
- 修正時注意到原本三個獨立 volatile 欄位在換 ID 的瞬間可能被讀成新舊混雜，改為單一不可變物件發布。
- 新測試第一次失敗是測試資料的問題：「全部占用」時一次完整掃描在這台機器上約 100 秒，測試裡沿用 60 秒到期的租約在第二次續約時已過期而被合法接手。改為與其他租約相同的 10 分鐘到期，沒有改程式行為。

## 2026-11-30 — 本機停止腳本正常關機

- 重啟本機環境時發現上一輪的 worker ID 租約沒有被釋放；查 log 沒有任何 graceful shutdown 紀錄，原因是 Git Bash 的 `kill` 在 Windows 直接終止 `java.exe`。這不是租約程式的問題，而是本機腳本的關機方式。
- 只在 local profile 開放 `/actuator/shutdown`，確認 K8s 使用的是 `kubernetes` profile，避免把端點帶到叢集。兩條路徑都實際執行過：舊設定的服務走強制終止，新設定走正常關機並釋放租約。
