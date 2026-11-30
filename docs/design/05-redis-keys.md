# 05 Redis Key 設計

| 項目 | 內容 |
|---|---|
| 對應 PRD | v1.1 |
| 狀態 | 已確認（2026-11-27） |
| 客戶端 | Spring Data Redis（`StringRedisTemplate`＋Lua `DefaultRedisScript`）、Redisson（分散式鎖、限流器） |

## 0. 規範

1. 格式：`mkt:<service>:<biz>:<id...>`，全部小寫，單字之間用 `-`。
2. 所有 key 集中定義在各服務的 `RedisKeys` 類別（`infrastructure/redis/RedisKeys.java`），以靜態方法產生，例：`RedisKeys.stock(campaignId, prizeId)`；禁止散落的字串。
3. **除了下表標示「常駐」的 key，全部都必須設定 TTL**。需要與值一起設定 TTL 時使用 `SET … EX` 或在 Lua 內 `EXPIRE`，不分兩次呼叫。
4. **Hash tag**：同一個 Lua 腳本會碰到的 key 必須在同一個 slot（為 Redis Cluster 預作準備，本機單節點也照此規則）。下表 key 中的 `{campaignId}` 是**字面上的大括號**，作為 hash tag，例：`mkt:campaign:stock:{1855000000000000001}:1855000000000000002`。
5. 值的編碼：數字以字串儲存；金額以「分」為整數；時間以 epoch 毫秒；結構化資料以 JSON。
6. 業務日 `yyyyMMdd` 一律依 `Asia/Taipei` 計算。
7. Redisson 的鎖與限流器 key 也遵守前綴規則；鎖由 Redisson 自動管理租約（watchdog），屬於「自帶過期」。

## 1. campaign-service

| Key | 型別 | 值 | TTL | 說明 |
|---|---|---|---|---|
| `mkt:campaign:meta:{campaignId}` | HASH | `status`、`playType`、`startAt`、`endAt`、`limitTotal`、`limitDaily`、`hasBudget`、`minMemberLevel`、`newCustomerOnly`、`audienceId`、`audienceVersion`、`audienceSnapshotId`、`mutexGroup`、`prizes`（JSON：id、機率、unitCostCents）、`preheatVersion` | `endAt + 7 天` | 預熱時寫入；狀態變更時更新 `status`。時間為 epoch 毫秒、未設定為空字串、`limitDaily = 0` 代表不限；`prizes` 中的 ID 與金額為字串（避免 Lua cjson 的 64-bit 精度問題） |
| `mkt:campaign:stock:{campaignId}:{prizeId}` | STRING | 剩餘庫存 | `endAt + 7 天` | Lua 扣減；追加庫存時 `INCRBY` |
| `mkt:campaign:budget:{campaignId}` | STRING | 剩餘預算（分） | `endAt + 7 天` | 未設定預算時不存在 |
| `mkt:campaign:user-total:{campaignId}` | HASH | field = userId，value = 已參與次數 | `endAt + 7 天` | 每人總限額 |
| `mkt:campaign:user-daily:{campaignId}:{yyyyMMdd}` | HASH | field = userId，value = 當日次數 | 48 小時 | 每人每日限額；Lua 首次寫入時設定 TTL |
| `mkt:campaign:journal:{campaignId}` | HASH | field = participationId，value = `userId\|prizeId\|seq\|costCents\|bizDate\|ts\|idemKey\|playType`（`prizeId = 0` 為未中獎） | `endAt + 7 天`（Lua 首次寫入時設定） | 扣減流水：參與的最終結果、交易訊息回查、對帳補寫；落庫後刪除 |
| `mkt:campaign:journal-idx:{campaignId}` | ZSET | member = participationId，score = ts | `endAt + 7 天` | 依時間掃描超過 2 分鐘未落庫的流水 |
| `mkt:campaign:idem:{userId}:{idempotencyKey}` | STRING | `PROCESSING` 或結果 JSON | `PROCESSING` 30 秒；最終結果 24 小時 | 參與冪等（暫時性錯誤刪除 key） |
| `mkt:campaign:idem-admin:{adminId}:{idempotencyKey}` | STRING | `PROCESSING` 或回應 JSON | 24 小時 | 管理端建立類 API 冪等（各服務同構，前綴改為該服務） |
| `mkt:campaign:rate:{campaignId}:{userId}:{epochSecond}` | STRING | 計數 | 2 秒 | 用戶級限流（固定視窗，每秒 2 次） |
| `mkt:campaign:mutex:{mutexGroup}:{userId}` | STRING | campaignId | 366 天 | 互斥群組佔位（P1）；參與被拒絕或未中獎時釋放（見 README 釐清事項 C1） |
| `mkt:campaign:blacklist:{type}` | ZSET | member = 值（userId／IP／deviceId），score = 到期 epoch 毫秒（永久 = `+inf`） | **常駐** | 查詢：`ZSCORE` > now 即命中。每分鐘由 DB 全量重建：寫入暫存 key `mkt:campaign:blacklist-tmp:{type}`（TTL 5 分鐘）→ `RENAME` → `PERSIST`，過期成員自然被排除 |
| `mkt:campaign:stats:{campaignId}` | STRING | 成效統計 JSON | 30 秒 | 管理端統計快取 |
| `mkt:campaign:lock:{jobName}` | Redisson Lock | — | watchdog | `status-job`、`preheat-job`、`reconcile-job`、`coupon-expire-job`、`blacklist-sync-job` |
| `mkt:campaign:lock:reconcile:{campaignId}` | Redisson Lock | — | watchdog | 單一活動對帳（排程與手動觸發互斥） |

**Lua 腳本（`resources/lua/`）**

| 腳本 | KEYS | 用途 |
|---|---|---|
| `participate.lua` | meta、stock、budget、user-total、user-daily、journal、journal-idx | 原子檢查＋扣減（見 [01-architecture §3.2](01-architecture.md#32-參與搶券抽獎)） |
| `revert.lua` | 同上 | 對帳回補：流水存在才回補並刪除流水（冪等） |
| `increase-stock.lua` | stock | 追加庫存：key 存在才 `INCRBY`（不建立沒有 TTL 的 key） |
| `extend.lua` | meta、stock…、budget、user-total、journal、journal-idx | 延後結束時間：更新 `meta.endAt` 並把所有 key 的到期時間改為新的 `endAt + 7 天` |
| `preheat.lua` | meta、budget、stock… | 預熱：只在 key 不存在時寫入庫存與預算（避免重複預熱覆蓋已扣減的值），`meta` 以新值覆蓋；全部 key 設同一個絕對到期時間（`endAt + 7 天`） |
| `set-status.lua` | meta | 只在 meta 存在時更新 `status`（狀態轉換後同步、排程每分鐘以 DB 為準補償），不會建立沒有 TTL 的 key |

## 2. audience-service

| Key | 型別 | 值 | TTL | 說明 |
|---|---|---|---|---|
| `mkt:audience:rule:{audienceId}:{versionNo}` | STRING | 版本 JSON（`ruleTree` 為內嵌字串；數值以字串保存，與平台 Long 序列化一致） | 1 小時 | 版本不可變，可以放心快取；讀取失敗時改查 DB |
| `mkt:audience:match:{audienceId}:{ref}:{userId}` | STRING | `1`／`0` | 60 秒 | 動態判斷結果快取（PRD 6.9.6）；`ref` = `v{versionNo}` 或 `s{snapshotId}` |
| `mkt:audience:user-basic:{userId}` | HASH | `memberLevel`、`registerAt`、`totalOrderCount` | 60 秒 | eligibility 用的用戶基本資料快取；屬性事件更新時刪除 |
| `mkt:audience:lock:{jobName}` | Redisson Lock | — | watchdog | `snapshot-scan-job`（重置過期快照）、`user-sync-job`、`snapshot-cleanup-job` |
| `mkt:audience:lock:snapshot:{snapshotId}` | Redisson Lock | — | watchdog | 單一快照計算 |

> 靜態快照成員判斷直接查 `uk_snapshot_user`（主鍵等級的點查），不另外把整個快照載入 Redis，避免 200 萬人的大 key；結果仍透過 `match` key 快取。

## 3. reach-service

| Key | 型別 | 值 | TTL | 說明 |
|---|---|---|---|---|
| `mkt:reach:freq:{userId}:{yyyyMMdd}` | HASH | field：`TOTAL`、`APP_PUSH`、`SMS`、`EMAIL`、`IN_APP`；`m:{dedupKey}`（已計數的訊息標記） | 48 小時 | 頻控計數（PRD 6.12）；標記讓計數冪等 |
| `mkt:reach:cooldown:{taskId}:{userId}` | STRING | 開啟冷卻期的事件 dedup key | 冷卻期（1–168 小時） | 事件任務冷卻期；同一事件的重送或並行副本（相同 dedup key）不受阻擋，其他事件記為 SKIPPED（DUPLICATE） |
| `mkt:reach:cart-pending:{taskId}:{userId}` | STRING | `cartAddAt` | 延遲分鐘＋10 分鐘 | 已有等待中的加購檢查（PRD 6.16.3） |
| `mkt:reach:last-paid:{userId}` | STRING | 最後付款 epoch 毫秒 | 25 小時 | 加購檢查判斷 t0 之後是否付款（最長延遲 24 小時） |
| `mkt:reach:settings:{settingKey}` | STRING | 設定 JSON | 60 秒 | 頻控、勿擾、通道限流設定快取；管理端修改時刪除 |
| `mkt:reach:active-tasks:{triggerType}` | STRING | ACTIVE 事件任務清單 JSON | 30 秒 | 事件消費端查任務用；任務狀態變更時刪除 |
| `mkt:reach:report:{taskId}` | STRING | 報表 JSON | 30 秒 | 任務報表快取 |
| `mkt:reach:channel-limiter:{channel}` | Redisson RRateLimiter | — | **常駐** | 通道全叢集限流（PRD 6.18）；設定變更時以 `setRate` 更新 |
| `mkt:reach:lock:{jobName}` | Redisson Lock | — | watchdog | `task-scheduler`、`deferred-compensation-job`、`retry-compensation-job` |
| `mkt:reach:lock:execution:{executionId}` | Redisson Lock | — | watchdog | 單一批次的分片建立 |

**頻控 Lua（`freq-acquire.lua`）**

```
KEYS[1] = mkt:reach:freq:{userId}:{yyyyMMdd}
ARGV    = channel, globalCap, channelCap, countsTowardGlobal(1/0), ttlSeconds, marker（訊息 dedup key）
0. 若 HEXISTS m:{marker} → 回傳 OK（已計數；分片重送、回應遺失的重試不會重複計數）
1. ch = HGET channel；若 ch ≥ channelCap → 回傳 CHANNEL_CAPPED
2. 若 countsTowardGlobal：total = HGET TOTAL；若 total ≥ globalCap → 回傳 GLOBAL_CAPPED
3. HINCRBY channel 1；若 countsTowardGlobal：HINCRBY TOTAL 1
4. HSET m:{marker} 1；EXPIRE KEYS[1] ttlSeconds；回傳 OK
```

`freq-release.lua`：發送最終失敗時依 `freq_biz_date` 回補，計數不會小於 0；只有刪得掉標記（確實計過）才扣減，所以回補也是冪等的。

一個分片（500 人）的站內信以 pipeline 一次送出，每 100 個一組（整組回應要在單一指令逾時 500 ms 內回來）；某組失敗時改逐人呼叫，有標記所以不會重複計數。

## 4. marketing-gateway

| Key | 型別 | TTL | 說明 |
|---|---|---|---|
| `mkt:gateway:rate:{rule}:{ip\|user\|admin}:{value}:{epochSecond}` | STRING | 2 秒 | Gateway 限流（每秒固定視窗，Lua `INCR`＋第一次設 `EXPIRE`）；規則見 `mkt.gateway.rate-limits` |

> **實作說明（M6）**：原設計使用 Spring Cloud Gateway 的 `RedisRateLimiter`，其 key 固定為 `request_rate_limiter.{id}.tokens`，無法完全符合前綴規範，且每條路由只能有一個 key 維度。改為自訂的固定視窗計數：key 完全符合 `mkt:<service>:…`、TTL 2 秒，同一路由可同時有 IP 與用戶兩種限制（IP 在驗證 token 之前檢查，用戶／管理者在驗證之後）。Redis 不可用時放行並計入 `mkt_gateway_rate_limit_errors_total`（各服務仍有自己的限流）。

## 5. 共通（marketing-common）

| Key | 型別 | 值 | TTL | 說明 |
|---|---|---|---|---|
| ~~`mkt:common:worker:{service}:{workerId}`~~ | — | — | — | 已移除（2026-11-30）：worker ID 租約改存在各服務的 `id_worker_lease` 表（[ADR-0012](../adr/0012-snowflake-worker-id-via-database-lease.md)） |

### 5.1 Elasticsearch 相關（audience、reach，common 實作）

| Key | 型別 | TTL | 說明 |
|---|---|---|---|
| `mkt:<service>:lock:es-index:<alias>` | Redisson Lock | watchdog | 啟動時建立 index／mapping 升版 reindex，只有一個副本執行 |
| `mkt:<service>:lock:es-rebuild:<alias>` | Redisson Lock | watchdog | 同一個 index 同時只有一個重建任務 |

## 6. 記憶體估算【假設】

| Key | 單一活動／任務規模 | 估算 |
|---|---|---|
| `user-total` HASH | 10 萬參與人 | 約 8 MB（listpack 轉 hashtable 後每 field 約 80 bytes） |
| `journal` HASH＋ZSET | 落庫後刪除，常態 < 1,000 筆 | < 1 MB |
| `freq` HASH | 每用戶每日一個 key；100 萬用戶 | 約 150 MB |
| `blacklist` ZSET | 1 萬筆 | < 1 MB |

> 熱點：單一活動的所有 key 因 hash tag 落在同一 slot（PRD 風險 R2）。本期接受；P2 可把庫存拆成多個分桶 key（`stock:{campaignId}:{prizeId}:{bucket}`），每個分桶使用不同 hash tag，並調整 Lua 為逐桶嘗試。
