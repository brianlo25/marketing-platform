# ADR 實作對照表

| 項目 | 內容 |
|---|---|
| 用途 | 每份 ADR 的決定，實作在哪個模組、哪個 class、第幾行 |
| 對應版本 | commit `51b474b`（2026-11-30）；ADR-0004／0012 兩節已更新到 worker ID 改用資料庫租約的版本；之後修改程式時行號可能位移，以 class 與方法名稱為準 |
| 路徑 | 連結相對於本檔（`docs/adr/`）；行號寫成 `L80` 或 `L80–88` |

模組簡稱：**common** = `marketing-common`、**gateway** = `marketing-gateway`、**campaign** / **audience** / **reach** / **mock** = 各 `*-service`。

## 總覽

| ADR | 主題 | 主要模組 | 關鍵 class |
|---|---|---|---|
| [0001](0001-outbox-for-db-change-events.md) | DB 變更事件用 Outbox | common（各服務使用） | `OutboxWriter`、`OutboxRelay` |
| [0002](0002-participation-with-transactional-message.md) | 參與使用交易訊息 | campaign | `ParticipationService`、`RocketMqParticipationMessenger`、`participate.lua` |
| [0003](0003-scheduling-task-table-and-timer-message.md) | 任務表排程＋定時訊息 | reach、campaign | `TaskScheduler`、`CampaignLifecycleJob`、`RetryService` |
| [0004](0004-snowflake-worker-id-via-redis-lease.md) | ~~Snowflake worker ID 用 Redis 租約~~（已被 0012 取代；Snowflake 位元配置仍有效） | common | `SnowflakeIdGenerator` |
| [0005](0005-application-level-dlq.md) | 應用層 DLQ | common | `MqConsumerSupport`、`DeadLetterController` |
| [0006](0006-jwt-with-spring-security-oauth2-jose.md) | JWT（spring-security-oauth2-jose） | gateway、mock、common | `TokenVerifier`、`IdentityFilter`、`MockTokenController`、`AdminAuthInterceptor` |
| [0007](0007-audience-rule-evaluation-in-memory.md) | 規則樹在記憶體判斷 | audience | `RuleNode`、`RuleEvaluator`、`SnapshotWorker` |
| [0008](0008-elasticsearch-read-model-sync.md) | MySQL → ES 讀取模型同步 | common、audience、reach | `EsDocumentWriter`、`EsIndexManager`、`EsRebuildService` |
| [0009](0009-rule-tree-to-es-candidate-query.md) | 規則樹轉 ES 候選查詢 | audience | `EsRuleQueryTranslator`、`EsCandidateSearch`、`EstimateService` |
| [0010](0010-container-images-and-kubernetes-layout.md) | 容器映像與 K8s 結構 | deploy | `Dockerfile`、Kustomize base／overlays |
| [0011](0011-operations-console-served-by-gateway.md) | Gateway 提供的營運後台 | gateway | `ConsoleFilter`、`static/console/` |
| [0012](0012-snowflake-worker-id-via-database-lease.md) | Snowflake worker ID 改用資料庫租約 | common（campaign、audience、reach 建表） | `LeaseWorkerIdProvider`、`MyBatisWorkerLeaseStore` |

---

## ADR-0001：DB 變更事件用 Outbox

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| 業務交易內寫入 `outbox_message` | common [`OutboxWriter.append()`](../../marketing-common/src/main/java/com/example/marketing/common/outbox/OutboxWriter.java#L49) L49 | 寫在呼叫者的交易內 |
| 交易提交後立即送出 | 同上 L71–73（`registerSynchronization` → `afterCommit`）→ [`OutboxRelay.sendAsync()`](../../marketing-common/src/main/java/com/example/marketing/common/outbox/OutboxRelay.java#L74) L74（取得租約 L82） | 非同步執行緒送出，不持有 DB 交易 |
| 每秒掃描補送、以條件更新取得租約 | [`OutboxRelay.scanOnce()`](../../marketing-common/src/main/java/com/example/marketing/common/outbox/OutboxRelay.java#L99) L99（租約 L104）、`start()` L182（`scheduleWithFixedDelay` L190）；[`OutboxMapper.xml` `claim`](../../marketing-common/src/main/resources/mapper/common/OutboxMapper.xml#L38) L38–42 | 以 `next_retry_at` 做 compare-and-set，多副本不會重複送 |
| 掃描間隔、租約、重試上限 | [`OutboxProperties`](../../marketing-common/src/main/java/com/example/marketing/common/outbox/OutboxProperties.java#L23) L23：`scanInterval` 1s L26、`lease` 30s L28、`maxRetries` 10 L29 | |
| 超過 10 次 → `FAILED`＋告警 | [`OutboxRelay.deliver()`](../../marketing-common/src/main/java/com/example/marketing/common/outbox/OutboxRelay.java#L112) L112（狀態判斷 L121、error log L125） | |
| 管理 API 重送 FAILED | common [`DeadLetterController.resendOutbox()`](../../marketing-common/src/main/java/com/example/marketing/common/mq/DeadLetterController.java#L103) L103 | 經 Gateway：`POST /api/v1/admin/dlq/{service}/outbox/{id}/resend` |
| 清除已送出的記錄 | [`OutboxRelay.purgeSent()`](../../marketing-common/src/main/java/com/example/marketing/common/outbox/OutboxRelay.java#L160) L160；`OutboxMapper.xml` `deleteSentBefore` L66 | |
| common 提供 auto-configuration | [`OutboxAutoConfiguration`](../../marketing-common/src/main/java/com/example/marketing/common/outbox/OutboxAutoConfiguration.java#L29) L29（relay L48、writer L56）；[`RocketMqOutboxSender.send()`](../../marketing-common/src/main/java/com/example/marketing/common/outbox/RocketMqOutboxSender.java#L25) L25 | |
| 各服務以 Flyway 建表 | campaign／audience／reach 各自的 `V1__create_infrastructure_tables.sql` L3（[campaign](../../campaign-service/src/main/resources/db/migration/V1__create_infrastructure_tables.sql#L3)、[audience](../../audience-service/src/main/resources/db/migration/V1__create_infrastructure_tables.sql#L3)、[reach](../../reach-service/src/main/resources/db/migration/V1__create_infrastructure_tables.sql#L3)） | |
| 各服務的使用點 | campaign [`OutboxCampaignEventPublisher`](../../campaign-service/src/main/java/com/example/marketing/campaign/infrastructure/mq/OutboxCampaignEventPublisher.java#L29) L29（狀態變更）、L37（發獎）、L45（券即將到期）、L55（核銷）；audience [`OutboxProfileChangeNotifier`](../../audience-service/src/main/java/com/example/marketing/audience/infrastructure/mq/OutboxProfileChangeNotifier.java#L34) L34；reach [`OutboxReachOutbox`](../../reach-service/src/main/java/com/example/marketing/reach/infrastructure/mq/OutboxReachOutbox.java#L29) L29（分片派發）、L38（觸達記錄變更） | |
| 測試 | `OutboxWriterTest`、`OutboxRelayTest`（common）、`CampaignStatusEventIT`（campaign） | |

## ADR-0002：參與使用交易訊息

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| 1. Java 端低成本預檢 | campaign [`ParticipationService.participate()`](../../campaign-service/src/main/java/com/example/marketing/campaign/application/participation/ParticipationService.java#L80) L80，內部類別 `Attempt` L126：活動快照 L142、黑名單（用戶／IP／裝置）L148–150、用戶級限流 L153、門檻 L157（`checkEligibility()` L209）、互斥 L158（`claimMutex()` L233）、用戶次數 L160、售罄預檢 L166–167 | 擋掉的請求不會產生 half message |
| 2. 送出 half message，在本地交易執行 Lua | [`RocketMqParticipationMessenger`](../../campaign-service/src/main/java/com/example/marketing/campaign/infrastructure/mq/RocketMqParticipationMessenger.java#L44) L44：`PRODUCER_GROUP = PID_CAMPAIGN_PARTICIPATION_TX` L46、`sendAndDeduct()` L74、`executeLocalTransaction()` L101；由 `ParticipationService.deduct()` L193 呼叫（L176） | |
| 3. 成功 COMMIT／拒絕 ROLLBACK／例外 UNKNOWN | 同上 L106–110 | |
| 4. Lua 原子扣減並寫入流水 | [`participate.lua`](../../campaign-service/src/main/resources/lua/participate.lua)：狀態與次數檢查 L13–31、庫存與預算 L34–47、扣減 L56–63、寫入 `journal` HASH 與 `journal-idx` L65–67；呼叫端 [`RedisParticipationCache.deduct()`](../../campaign-service/src/main/java/com/example/marketing/campaign/infrastructure/redis/RedisParticipationCache.java#L186) L186；key 定義 [`RedisKeys.journal()`](../../campaign-service/src/main/java/com/example/marketing/campaign/infrastructure/redis/RedisKeys.java#L40) L40、`journalIndex()` L45 | |
| 5. 回查：流水存在 COMMIT，超過 10 秒 ROLLBACK | `RocketMqParticipationMessenger.checkLocalTransaction()` L118（COMMIT L123、`ROLLBACK_AFTER` 10s L48、判斷 L126–127） | |
| 6. 落庫後刪除流水 | [`ParticipationPersistListener.handle()`](../../campaign-service/src/main/java/com/example/marketing/campaign/interfaces/mq/ParticipationPersistListener.java#L30) L30 → [`ParticipationPersister.persistFromJournal()`](../../campaign-service/src/main/java/com/example/marketing/campaign/application/participation/ParticipationPersister.java#L43) L43、`persist()` L58（寫入 L62、刪除流水 L74） | DB 唯一索引兜底 |
| 6. 對帳處理超過 2 分鐘未落庫的流水 | [`ReconcileService`](../../campaign-service/src/main/java/com/example/marketing/campaign/application/participation/ReconcileService.java#L52) L52：`SETTLE_TIME` 2 分鐘 L59、`runScheduled()` L95、`run()` L127（補寫／回補 L141–149）；[`ReconcilePolicy.compare()`](../../campaign-service/src/main/java/com/example/marketing/campaign/domain/participation/ReconcilePolicy.java#L23) L23；排程 [`CampaignJobScheduler.reconcile()`](../../campaign-service/src/main/java/com/example/marketing/campaign/interfaces/job/CampaignJobScheduler.java#L50) L50–53（每 5 分鐘） | 衝突時在 Redis 回補，只會少賣，不會超賣 |
| 測試 | `RocketMqParticipationMessengerTest`、[`ParticipationIT.thousandConcurrentRequestsNeverOversell()`](../../campaign-service/src/test/java/com/example/marketing/campaign/ParticipationIT.java#L144) L144（超賣測試）、`ParticipationOperationsIT`（對帳） | |

## ADR-0003：任務表排程＋定時訊息

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| 定時批量任務：`schedule_at`＋每 10 秒排程＋Redisson 鎖 | reach [`TaskScheduler.runOnce()`](../../reach-service/src/main/java/com/example/marketing/reach/application/TaskScheduler.java#L79) L79（全域鎖 L80、每個執行批次的鎖 L84）、`startDue()` L91（建立執行批次 L95）；排程 [`ReachJobScheduler.tasks()`](../../reach-service/src/main/java/com/example/marketing/reach/interfaces/job/ReachJobScheduler.java#L27) L27–29（`PT10S`）；鎖 common [`RedissonJobLock.runExclusive()`](../../marketing-common/src/main/java/com/example/marketing/common/lock/RedissonJobLock.java#L20) L20 | |
| `uk_task` 防止重複建立執行批次 | [`V2__create_reach_tables.sql`](../../reach-service/src/main/resources/db/migration/V2__create_reach_tables.sql#L75) L75 | `insert` 失敗即略過（`TaskScheduler` L95–97） |
| 任務完成 | `TaskScheduler.complete()` L202 | 所有分片完成後才完成 |
| 活動自動開始／結束（每分鐘） | campaign [`CampaignLifecycleJob.runOnce()`](../../campaign-service/src/main/java/com/example/marketing/campaign/application/CampaignLifecycleJob.java#L79) L79（鎖 L80）、`runLocked()` L83、`systemTransition()` L111；排程 `CampaignJobScheduler` L44（`PT60S`） | 參與時仍以時間精確判斷 |
| 勿擾延後、發送重試、加購檢查用定時訊息 | reach [`RocketMqReachMessaging`](../../reach-service/src/main/java/com/example/marketing/reach/infrastructure/mq/RocketMqReachMessaging.java#L25) L25：`sendRetry()` L44、`deferredSend()` L52、`cartCheck()` L60、`send()` L84 | topic `MKT_REACH_DELAYED` |
| 狀態落庫（`DEFERRED`＋`deferred_until`、`next_retry_at`） | [`SendService`](../../reach-service/src/main/java/com/example/marketing/reach/application/SendService.java#L212) L212–216（延後）、L261（重試） | |
| 消費端先檢查 DB 狀態 | [`DelayedListener.handle()`](../../reach-service/src/main/java/com/example/marketing/reach/interfaces/mq/DelayedListener.java#L43) L43（依 tag 分派 L46／L53／L60）→ [`RetryService.retry()`](../../reach-service/src/main/java/com/example/marketing/reach/application/RetryService.java#L64) L64、`deferred()` L75（只處理 `DEFERRED` L77）；加購檢查 [`EventTriggerService.cartCheck()`](../../reach-service/src/main/java/com/example/marketing/reach/application/EventTriggerService.java#L112) L112 | 補償造成的重複投遞不會重複發送 |
| 補償：每分鐘重送逾期的延後與重試 | `RetryService.compensateDeferred()` L117、`compensate()` L137；排程 `ReachJobScheduler` L33–35、L39–41 | |
| 測試 | `CampaignLifecycleIT`（campaign）、`ScheduledReachIT`、`EventReachIT`、`ReachJobSchedulerTest`（reach） | |

## ADR-0004：Snowflake worker ID 用 Redis 租約（已被 ADR-0012 取代）

worker ID 的分配已改為資料庫租約，Redis 實作（`RedisLeaseWorkerIdProvider`、`CommonRedisKeys`）已移除，見 [ADR-0012](#adr-0012snowflake-worker-id-改用資料庫租約)。以下 Snowflake 本身的設計仍然有效：

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| 3. 41 bits 毫秒、epoch 2026-01-01、12 bits 序號 | [`SnowflakeIdGenerator`](../../marketing-common/src/main/java/com/example/marketing/common/id/SnowflakeIdGenerator.java#L12) L12：`EPOCH_MILLIS` L17、`SEQUENCE_BITS` L19、`nextId()` L40 | |
| 4. 時鐘回撥 ≤ 5ms 等待、> 5ms 例外 | 同上 `MAX_BACKWARD_MILLIS` L22、判斷 L45–47、`waitUntilAtLeast()` L78 | |
| 測試 | `SnowflakeIdGeneratorTest`（common） | |

## ADR-0005：應用層 DLQ

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| 1. 未到最後一次 → 丟出例外讓 RocketMQ 重試 | common [`MqConsumerSupport.consume()`](../../marketing-common/src/main/java/com/example/marketing/common/mq/MqConsumerSupport.java#L59) L59（最後一次判斷 L79） | 各服務的 consumer 繼承 [`EnvelopeListener`](../../marketing-common/src/main/java/com/example/marketing/common/mq/EnvelopeListener.java#L13) L13 |
| 2. 最後一次或不可重試 → 寫入 `mq_dead_letter` 並 ACK，增加指標 | 不可重試 L75（`NonRetryableMessageException`、反序列化失敗 L117–121）、`deadLetter()` L125、`mkt_dlq_messages_total` L141；[`DeadLetterMapper.xml` `insert`](../../marketing-common/src/main/resources/mapper/common/DeadLetterMapper.xml#L28) L28 | |
| 消費冪等（已處理記錄） | `MqConsumerSupport.markProcessed()` L103；`DeadLetterMapper.xml` `insertConsumeRecord` L67 | |
| 建表 | 各服務 `V1__create_infrastructure_tables.sql`：`mq_consume_record` L18、`mq_dead_letter` L27 | |
| 3. 管理 API：查詢、詳情、重送、忽略 | [`DeadLetterController`](../../marketing-common/src/main/java/com/example/marketing/common/mq/DeadLetterController.java#L36) L36：`search()` L52、`get()` L69、`resend()` L77、`ignore()` L92；註冊於 [`MqConsumerAutoConfiguration`](../../marketing-common/src/main/java/com/example/marketing/common/mq/MqConsumerAutoConfiguration.java#L45) L45 | |
| Gateway 依服務轉送 | gateway [`GatewayRoutes.serviceScoped()`](../../marketing-gateway/src/main/java/com/example/marketing/gateway/config/GatewayRoutes.java#L42) L42–44 | `/api/v1/admin/dlq/{service}/**` |
| 4. 原生 `%DLQ%` 的 `mqadmin` 運維說明 | [`docs/design/04-mq.md` §9](../design/04-mq.md#9-原生-dlq-的查看與重放運維) | 查看、重放、權限（2026-11-30 補上，指令已在本機 broker 實測） |
| 測試 | `MqConsumerSupportTest`（common）、`ParticipationOperationsIT`（campaign，DLQ／outbox 重送） | |

## ADR-0006：JWT（spring-security-oauth2-jose）

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| Gateway 只引入 `spring-security-oauth2-jose` | [`marketing-gateway/pom.xml`](../../marketing-gateway/pom.xml#L33) L33；排除預設帳號 [`application.yml`](../../marketing-gateway/src/main/resources/application.yml#L12) L12 | 實作補充 |
| admin、app 兩個 decoder，驗證 `iss`、`exp`、HS256 | gateway [`TokenVerifier`](../../marketing-gateway/src/main/java/com/example/marketing/gateway/auth/TokenVerifier.java#L20) L20：`admin()` L36、`app()` L50、`userId()` L55、`decoder()` L67；bean `GatewayConfiguration` L45 | |
| 依路徑前綴選用、注入身分 header | [`IdentityFilter.filter()`](../../marketing-gateway/src/main/java/com/example/marketing/gateway/auth/IdentityFilter.java#L60) L60、`authenticate()` L78、`forward()` L104（移除客戶端自帶的 header） | |
| mock-service 以 `NimbusJwtEncoder` 簽發，只在 local 啟用 | mock [`MockTokenController`](../../mock-service/src/main/java/com/example/marketing/mock/token/MockTokenController.java#L44) `@ConditionalOnProperty` L44、`admin()` L65、`app()` L76、`issue()` L85、`encoder()` L97；開關 [`application-local.yml`](../../mock-service/src/main/resources/application-local.yml#L11) L11–12 | |
| 下游服務只讀 header，角色由 common interceptor 檢查 | common [`AdminAuthInterceptor.preHandle()`](../../marketing-common/src/main/java/com/example/marketing/common/security/AdminAuthInterceptor.java#L21) L21、`requiredRole()` L43；[`RequireRole`](../../marketing-common/src/main/java/com/example/marketing/common/security/RequireRole.java#L16) L16；[`Role.includes()`](../../marketing-common/src/main/java/com/example/marketing/common/security/Role.java#L21) L21；[`AdminPrincipalArgumentResolver`](../../marketing-common/src/main/java/com/example/marketing/common/security/AdminPrincipalArgumentResolver.java#L14) L14、[`UserPrincipalArgumentResolver`](../../marketing-common/src/main/java/com/example/marketing/common/security/UserPrincipalArgumentResolver.java#L16) L16 | |
| 測試 | `GatewayRoutingIT`（gateway）、`AdminAuthInterceptorTest`（common）、`MockTokenIT`、`MockTokenConditionTest`（mock） | |

## ADR-0007：規則樹在記憶體判斷

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| domain 定義 sealed `RuleNode` | audience [`RuleNode`](../../audience-service/src/main/java/com/example/marketing/audience/domain/rule/RuleNode.java#L12) L12：`AndNode` L14、`OrNode` L20、`AttributeCondition` L30、`BehaviorCondition` L39 | 不依賴框架 |
| `RuleEvaluator` 以 `UserFacts` 判斷 | [`RuleEvaluator`](../../audience-service/src/main/java/com/example/marketing/audience/domain/rule/RuleEvaluator.java#L32) L32：`matches()` L40、`evaluate()` L47、`attribute()` L60、`behavior()` L87；[`UserFacts`](../../audience-service/src/main/java/com/example/marketing/audience/domain/rule/UserFacts.java#L12) L12 | 缺值不成立 |
| 規則驗證與編譯（深度、葉節點、運算子） | [`RuleTreeCompiler.compile()`](../../audience-service/src/main/java/com/example/marketing/audience/domain/rule/RuleTreeCompiler.java#L57) L57 | |
| 快照每頁 1,000 人 | [`SnapshotWorker`](../../audience-service/src/main/java/com/example/marketing/audience/application/SnapshotWorker.java#L46) L46：`PAGE_SIZE` L48、`compute()` L114、`fromMySql()` L193（分頁 L198）、`evaluate()` L217、`write()` L230 | |
| 3 個固定 SQL 載入事實 | port [`UserFactsLoader`](../../audience-service/src/main/java/com/example/marketing/audience/domain/rule/UserFactsLoader.java#L12) L12；實作 [`MyBatisUserFactsLoader`](../../audience-service/src/main/java/com/example/marketing/audience/infrastructure/persistence/MyBatisUserFactsLoader.java#L23) L23：`page()` L36、`load()` L43、`enrich()` L57（標籤值 L65、行為 L70）；SQL：[`UserProfileMapper.xml`](../../audience-service/src/main/resources/mapper/UserProfileMapper.xml#L50) `findByIds` L50／`findPage` L56、[`TagMapper.xml`](../../audience-service/src/main/resources/mapper/TagMapper.xml#L51) `findValues` L51、[`BehaviorMapper.xml`](../../audience-service/src/main/resources/mapper/BehaviorMapper.xml#L17) `load` L17 | 行為只取規則用到的事件與最大窗口 |
| 動態判斷，結果快取 60 秒 | [`MatchService.match()`](../../audience-service/src/main/java/com/example/marketing/audience/application/MatchService.java#L66) L66、`bySnapshot()` L98、`byVersion()` L116、`cached()` L134；`MATCH_TTL` [`RedisAudienceCaches`](../../audience-service/src/main/java/com/example/marketing/audience/infrastructure/redis/RedisAudienceCaches.java#L31) L31；參與門檻 [`EligibilityService`](../../audience-service/src/main/java/com/example/marketing/audience/application/EligibilityService.java#L23) L23 | |
| 測試 | `RuleEvaluatorTest`、`RuleTreeCompilerTest`、`SnapshotIT`、`BehaviorMatchIT`、`EligibilityIT`（audience） | |

## ADR-0008：MySQL → ES 讀取模型同步

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| 1. 交易內寫 outbox 事件（每則 ≤ 500 個 ID） | audience [`OutboxProfileChangeNotifier`](../../audience-service/src/main/java/com/example/marketing/audience/infrastructure/mq/OutboxProfileChangeNotifier.java#L34) L34；reach [`OutboxReachOutbox`](../../reach-service/src/main/java/com/example/marketing/reach/infrastructure/mq/OutboxReachOutbox.java#L38) L38 | 沿用 ADR-0001 relay |
| 2. 同步消費端組成完整文件 | audience [`ProfileIndexListener.handle()`](../../audience-service/src/main/java/com/example/marketing/audience/interfaces/mq/ProfileIndexListener.java#L33) L33（`UserProfileDocuments`）；reach [`RecordIndexListener.handle()`](../../reach-service/src/main/java/com/example/marketing/reach/interfaces/mq/RecordIndexListener.java#L32) L32（`ReachRecordDocuments`） | |
| 2. bulk index、`external_gte`、409 略過 | common [`EsDocumentWriter.write()`](../../marketing-common/src/main/java/com/example/marketing/common/es/EsDocumentWriter.java#L44) L44、`writeIndex()` L74（`VersionType.ExternalGte` L82）、`CONFLICT = 409` L23 | |
| 3. 寫入目標＝別名＋`_rebuild` 別名（快取 5 秒） | [`EsIndexManager.writeTargets()`](../../marketing-common/src/main/java/com/example/marketing/common/es/EsIndexManager.java#L175) L175（快取 L178–180）；[`EsIndexNames`](../../marketing-common/src/main/java/com/example/marketing/common/es/EsIndexNames.java#L32) L32（`_rebuild`）；[`EsProperties`](../../marketing-common/src/main/java/com/example/marketing/common/es/EsProperties.java#L21) `writeTargetCacheTtl` 5s L21 | |
| 3. 建立 `_rebuild` 別名後等待才讀 MySQL | `EsProperties.rebuildStartDelay` L22；[`EsRebuildService.run()`](../../marketing-common/src/main/java/com/example/marketing/common/es/EsRebuildService.java#L96) L96（等待 L104） | 預設 6 秒（決定第 3 點寫 5 秒），須大於快取 TTL；已記在 ADR-0008「實作補充」 |
| 4. 啟動時 ensure、mapping 升級時 reindex 並切換別名、Redisson 鎖 | [`EsIndexManager`](../../marketing-common/src/main/java/com/example/marketing/common/es/EsIndexManager.java#L34) L34：`lockKey()` L79、`ensureAll()` L86、`ensure()` L99、`doEnsure()` L112、`updateAliases()` L301 | |
| 5. 重建：分頁讀 MySQL、每批 500、`refresh_interval: -1` | `EsIndexManager.beginRebuild()` L196（L194 說明）、`completeRebuild()` L209；`EsRebuildService.start()` L60；`EsProperties.rebuildBatchSize` 500 L23；資料來源 `EsRebuildSource`（audience `UserProfileRebuildSource`、reach [`EsReachRecordIndex`](../../reach-service/src/main/java/com/example/marketing/reach/infrastructure/es/EsReachRecordIndex.java#L19) L19） | |
| 進度表 `es_rebuild_job` | audience `V4__create_es_rebuild_job.sql`、reach `V3__create_es_rebuild_job.sql`；`EsRebuildJobMapper.xml` | |
| 管理 API | [`EsAdminController`](../../marketing-common/src/main/java/com/example/marketing/common/es/EsAdminController.java#L28) L28：`list()` L43、`rebuild()` L49、`job()` L60 | |
| Mapping 檔（`dynamic: strict`） | [`audience-service/src/main/resources/es/mkt_user_profile.json`](../../audience-service/src/main/resources/es/mkt_user_profile.json)、[`reach-service/src/main/resources/es/mkt_reach_record.json`](../../reach-service/src/main/resources/es/mkt_reach_record.json) | |
| 測試 | `EsIndexManagerIT`、`EsIndexNamesTest`（common）、`ProfileIndexSyncIT`（audience）、`ReachRecordIndexIT`（reach） | 含重複消費冪等 |

## ADR-0009：規則樹轉 ES 候選查詢

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| 1. `RuleNode` → `Translation(query, exact)` | audience [`EsRuleQueryTranslator`](../../audience-service/src/main/java/com/example/marketing/audience/infrastructure/es/EsRuleQueryTranslator.java#L37) L37：`translate()` L42、`node()` L46（AND→filter、OR→should）、`Translation` L359 | 放在 infrastructure 層 |
| 屬性精確翻譯；年齡→生日、新客→註冊時間＋訂單數 | `attribute()` L66、`age()` L142、`newCustomer()` L188、`customTag()` L201 | |
| 行為條件以 0 代入判斷 | `behavior()` L222、`holdsForEveryPositiveCount()` L241、`holdsForNoPositiveCount()` L251、`holds()` L262 | |
| 2. 靜態快照：PIT＋`search_after` 取候選 | port [`CandidateSearch`](../../audience-service/src/main/java/com/example/marketing/audience/domain/rule/CandidateSearch.java#L12) L12；[`EsCandidateSearch.open()`](../../audience-service/src/main/java/com/example/marketing/audience/infrastructure/es/EsCandidateSearch.java#L42) L42、`PitScan.next()` L99；[`SnapshotWorker.fromCandidates()`](../../audience-service/src/main/java/com/example/marketing/audience/application/SnapshotWorker.java#L169) L169 | |
| 2. ES 失敗：清除成員並以 MySQL 全量重算 | `SnapshotWorker.compute()` L126、L138–139；`clearMembers()` L263 | |
| 3. 人數預估：精確用 `_count`，否則抽樣 2,000 | [`EstimateService.estimate()`](../../audience-service/src/main/java/com/example/marketing/audience/application/EstimateService.java#L57) L57、`fromCandidates()` L71、`fromMySql()` L99；`FULL_EVALUATION_LIMIT` L35、`ES_SAMPLE` L36；`EsCandidateSearch.count()` L55、`sample()` L67 | |
| 4. 動態判斷與 eligibility 不使用 ES | `MatchService`、`EligibilityService`（見 ADR-0007） | |
| 5. 正確性測試 | [`EsRuleQueryIT`](../../audience-service/src/test/java/com/example/marketing/audience/EsRuleQueryIT.java#L159) L159（屬性精確）、L193（行為）、L205（巢狀群組超集合）；`SnapshotIT`、`AudienceAdminIT`（預估） | |

## ADR-0010：容器映像與 K8s 結構

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| 1. 共用 Dockerfile（temurin 17 JRE、UID 10001、`MaxRAMPercentage=75`、UTC） | [`deploy/docker/Dockerfile`](../../deploy/docker/Dockerfile#L4) L4（FROM）、L6（`ARG MODULE`）、L13（USER）、L14（`JAVA_TOOL_OPTIONS`） | |
| 1. 建置全部映像，可載入 kind／minikube | [`scripts/build-images.sh`](../../scripts/build-images.sh#L24) L24–25 | |
| 2. Spring Cloud Kubernetes 只在 `kubernetes` profile 啟用 | 各服務 `src/main/resources/application-kubernetes.yml` L6（`config.import: optional:kubernetes:`）、L8–9（discovery） | 5 個服務相同 |
| 2. 叢集內 `MKT_*_URL` 為 Service DNS | [`deploy/k8s/base/platform-config.yaml`](../../deploy/k8s/base/platform-config.yaml#L18) L18–21 | |
| 2. RBAC 只讀 services／endpoints／pods／configmaps | [`deploy/k8s/base/rbac.yaml`](../../deploy/k8s/base/rbac.yaml#L8) L8、L13 | |
| 4. base：probes、preStop sleep 5 秒 | [`deploy/k8s/base/campaign/deployment.yaml`](../../deploy/k8s/base/campaign/deployment.yaml#L70)：startupProbe L70（`failureThreshold` 120 × 5 秒＝10 分鐘，L74–75）、readiness L76、liveness L82、preStop L89–92 | gateway／audience／reach 相同 |
| 4. local overlay：Secret、mock-service、中介軟體、NodePort、副本數 | [`deploy/k8s/overlays/local/kustomization.yaml`](../../deploy/k8s/overlays/local/kustomization.yaml#L12)：`secretGenerator` L12、patches L18、資源 L42–44、NodePort L91、gateway mock 路由 L105–106、replicas／HPA 上限 L112／L122；`infra/*.yaml`、`mock/*.yaml` | 實作補充 |
| local MySQL 降低 fsync | [`infra/mysql.yaml`](../../deploy/k8s/overlays/local/infra/mysql.yaml#L36) L36；[`deploy/docker-compose.yml`](../../deploy/docker-compose.yml#L28) L28–31 | 只限本機 |
| topic 初始化以輸出判斷並確認路由 | [`deploy/init/rocketmq/init-topics.sh`](../../deploy/init/rocketmq/init-topics.sh#L15) L15、`has_route()` L26、補建 L51–56 | 實作補充 |
| 4. prod overlay：外部中介軟體、Ingress、ES 安全、信任 `X-Forwarded-For` | [`deploy/k8s/overlays/prod/kustomization.yaml`](../../deploy/k8s/overlays/prod/kustomization.yaml#L11)：images L11、patches L25、ES https L41；`ingress.yaml`；[`base/gateway/configmap.yaml`](../../deploy/k8s/base/gateway/configmap.yaml#L12) L12（local 覆寫為 false） | |
| 3. log 不改 JSON | 無程式變更（各服務 log pattern 帶 traceId） | |
| 驗證 | 沒有 Java 測試；在 Docker Desktop K8s 實際部署驗證（`docs/progress.md`「M8 後續」） | |

## ADR-0011：Gateway 提供的營運後台

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| `/console` 轉址、CSP 等安全標頭、可關閉 | gateway [`ConsoleFilter`](../../marketing-gateway/src/main/java/com/example/marketing/gateway/web/ConsoleFilter.java#L28) L28：`CONTENT_SECURITY_POLICY` L33、`filter()` L51；bean [`GatewayConfiguration.consoleFilter()`](../../marketing-gateway/src/main/java/com/example/marketing/gateway/config/GatewayConfiguration.java#L57) L57；開關 [`application.yml`](../../marketing-gateway/src/main/resources/application.yml#L55) L55–57 | `MKT_GATEWAY_CONSOLE_ENABLED` |
| 靜態頁（原生 ES modules） | `marketing-gateway/src/main/resources/static/console/`：`index.html`、`css/console.css`、[`js/app.js`](../../marketing-gateway/src/main/resources/static/console/js/app.js#L54)（router `match()` L54、`render()` L122） | |
| token 存 `sessionStorage`、多身分切換 | [`js/api.js`](../../marketing-gateway/src/main/resources/static/console/js/api.js#L52)：`identities` L52、`appUser` L89、`request()` L121、`admin()` L155 | |
| 只用 `textContent` 建立 DOM；樣式走 CSSOM | [`js/ui.js`](../../marketing-gateway/src/main/resources/static/console/js/ui.js#L3)：`el()` L3（`style` 處理 L18）、`lazy()` L307 | 符合 CSP `style-src 'self'` |
| 規則樹編輯器 | [`js/pages/rules.js`](../../marketing-gateway/src/main/resources/static/console/js/pages/rules.js#L53)：`serialize()` L29、`builder()` L53、`ruleText()` L194 | |
| 各頁面 | `js/pages/`：`dashboard`、`login`、`campaigns`、`audiences`、`templates`、`tasks`、`summary`、`settings`、`ops`、`simulator` | |
| 測試 | [`ConsoleFilterTest`](../../marketing-gateway/src/test/java/com/example/marketing/gateway/web/ConsoleFilterTest.java)、[`GatewayConsoleIT`](../../marketing-gateway/src/test/java/com/example/marketing/gateway/GatewayConsoleIT.java)（走訪所有 import） | 另以 headless Chrome 實測（progress） |

---

## ADR-0012：Snowflake worker ID 改用資料庫租約

| 決策要點 | 實作位置 | 說明 |
|---|---|---|
| 1. 各服務 schema 的 `id_worker_lease` | campaign／audience／reach 的 `V5__create_id_worker_lease.sql`（[campaign](../../campaign-service/src/main/resources/db/migration/V5__create_id_worker_lease.sql)、[audience](../../audience-service/src/main/resources/db/migration/V5__create_id_worker_lease.sql)、[reach](../../reach-service/src/main/resources/db/migration/V5__create_id_worker_lease.sql)） | 三份內容相同（有測試檢查）；主鍵為 worker ID |
| 2. 到期用資料庫時鐘 | [`WorkerLeaseMapper.xml`](../../marketing-common/src/main/resources/mapper/common/WorkerLeaseMapper.xml#L10) `expiresAt` L10（`UTC_TIMESTAMP(3)`） | |
| 3. 取得：`INSERT IGNORE`，否則接手已過期的 | [`MyBatisWorkerLeaseStore.acquire()`](../../marketing-common/src/main/java/com/example/marketing/common/id/MyBatisWorkerLeaseStore.java#L26) L26；SQL `insertIfAbsent` L12、`takeOverExpired` L17；從隨機起點嘗試 [`LeaseWorkerIdProvider.leaseAny()`](../../marketing-common/src/main/java/com/example/marketing/common/id/LeaseWorkerIdProvider.java#L175) L175（L180），由 `start()` L83 呼叫 | |
| 4. 續約：延長／整列消失時取回 | `MyBatisWorkerLeaseStore.renew()` L33；SQL `extend` L24；[`LeaseWorkerIdProvider.renew()`](../../marketing-common/src/main/java/com/example/marketing/common/id/LeaseWorkerIdProvider.java#L129) L129（`RECLAIMED` L141）；結果列舉 [`WorkerLeaseStore.Renewal`](../../marketing-common/src/main/java/com/example/marketing/common/id/WorkerLeaseStore.java#L29) L29 | |
| 4. 實作補充：被接手時換一個 worker ID | `renew()` 的 `TAKEN` L147 → `switchWorkerId()` L162；狀態一次發布 `State` L62 | 1024 個都被占用時停用，每次續約再試 |
| 5. 超過 40 秒未續約 → 停止產生 ID、readiness DOWN | `LeaseWorkerIdProvider.isLeaseValid()` L111、`workerId()` L96；[`IdGeneratorAutoConfiguration.idGeneratorHealthIndicator()`](../../marketing-common/src/main/java/com/example/marketing/common/id/IdGeneratorAutoConfiguration.java#L104) L104；時間設定 [`IdGeneratorProperties`](../../marketing-common/src/main/java/com/example/marketing/common/id/IdGeneratorProperties.java#L16) L21–23 | 60s／20s／40s 不變 |
| 6. 關機時釋放 | `LeaseWorkerIdProvider.close()` L206（L218，只刪自己持有的列）；SQL `release` L30 | |
| 7. 程式結構與自動設定 | `IdGeneratorAutoConfiguration`：`DatabaseLeaseWorkerIdConfiguration` L64（建立 store L77）、`FixedWorkerIdConfiguration` L48（mock-service）、缺少兩者時啟動失敗 `MISSING_WORKER_ID` L37；[`WorkerLeaseMapper`](../../marketing-common/src/main/java/com/example/marketing/common/id/WorkerLeaseMapper.java#L10) L10 | |
| 8. prod MySQL 須提交即持久 | 部署前提，無程式；本機 `deploy/docker-compose.yml` L28–31 為每秒 fsync（只限本機） | |
| 測試 | [`DatabaseLeaseWorkerIdProviderIT`](../../marketing-common/src/test/java/com/example/marketing/common/id/DatabaseLeaseWorkerIdProviderIT.java#L149)：同時搶同一個 ID 只有 1 個成功 L149、過期後才可接手 L138、被接手時換 ID L179、全部占用時停用並在有空位時恢復 L200、整列消失時取回 L242、斷線超過租約後恢復 L256、不搶回被接手的租約 L276 等 13 個；`IdGeneratorAutoConfigurationTest`；各服務 `*ApplicationIT.idGeneratorUsesDatabaseWorkerLease()` | 使用真實 MySQL 與實際部署的 migration |

## 與 ADR 不一致或未完成的地方

整理本表時發現兩處，已於 2026-11-30 處理：

| ADR | 項目 | 處理 |
|---|---|---|
| 0005 | 第 4 點「運維文件說明如何用 `mqadmin` 查看原生 `%DLQ%`」原本沒有寫 | 補在 [`docs/design/04-mq.md` §9](../design/04-mq.md#9-原生-dlq-的查看與重放運維) |
| 0008 | 建立 `_rebuild` 別名後的等待，實作是 6 秒（ADR 寫 5 秒） | 實作正確（須大於 5 秒的寫入目標快取），在 [ADR-0008 實作補充](0008-elasticsearch-read-model-sync.md#實作補充2026-11-30) 說明原因 |
