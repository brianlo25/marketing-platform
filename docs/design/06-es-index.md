# 06 Elasticsearch Index 設計

| 項目 | 內容 |
|---|---|
| 對應 PRD | v1.4（6.9.7、6.20、AUD-014～016、RCH-026～029、PLT-013） |
| 狀態 | 已確認（2026-11-28，自我檢查通過） |
| 版本 | Elasticsearch 8.x；客戶端 Spring Data Elasticsearch（Spring Boot 3.2 管理的版本），程式使用底層的 Elasticsearch Java API Client（`ElasticsearchClient`） |
| 相關 | [ADR-0008](../adr/0008-elasticsearch-read-model-sync.md)（同步與 index 生命週期）、[ADR-0009](../adr/0009-rule-tree-to-es-candidate-query.md)（規則樹轉 ES 查詢） |

---

## 0. 共通約定

### 0.1 定位

ES 是**讀取模型**，MySQL 是權威來源（CLAUDE.md 6.7、PRD 6.20）。

| 可以用 ES | 不可以只用 ES |
|---|---|
| 圈人候選名單、人數預估、明細多條件查詢、成效彙總 | 參與門檻、動態判斷、發送前的資格檢查、頻控、報表以外的任何業務決策 |

### 0.2 命名

| 項目 | 規則 | 例 |
|---|---|---|
| 別名（程式只用它讀寫） | `mkt_<biz>` | `mkt_user_profile` |
| 實體 index（首次建立、mapping 版本升級） | `<alias>_v<mappingVersion>` | `mkt_user_profile_v1` |
| 實體 index（全量重建） | `<alias>_v<mappingVersion>_<yyyyMMddHHmmss>`（UTC） | `mkt_user_profile_v1_20261128093000` |
| 重建中的目標別名 | `<alias>_rebuild` | `mkt_user_profile_rebuild` |

- mapping 檔放在各服務 `src/main/resources/es/<alias>.json`（`settings` ＋ `mappings`），`mappings._meta.version` 為 mapping 版本；改 mapping 必須升版本號。
- 所有 mapping 設 `"dynamic": "strict"`：寫入未定義的欄位會失敗，避免 mapping 被意外擴充。
- 精確比對的欄位用 `keyword`；本期沒有需要全文搜尋的欄位，所以不使用 `text`。
- 時間欄位存 UTC（`date`，`strict_date_optional_time`）；業務日欄位存 `Asia/Taipei` 的日期（`date`，`yyyy-MM-dd`）。
- 本機／測試：單節點、`number_of_replicas: 0`、`number_of_shards: 1`；生產值由 overlay 設定（M7）。

### 0.3 共用元件（marketing-common `es` 套件，PLT-013）

| 元件 | 職責 |
|---|---|
| `EsIndexDefinition` | 別名、mapping 版本、mapping 檔路徑 |
| `EsIndexManager` | 啟動時 `ensure`：別名不存在 → 建 `_v<N>` 並加別名；別名指向較舊版本 → 建新版 index、`_reindex`、原子切換別名、刪除舊 index（以 Redisson 鎖保證只有一個副本執行）；別名指向較新版本 → 只記錄警告，不降版。重建時建立目標 index 與 `_rebuild` 別名、完成時切換。 |
| `EsDocumentWriter` | bulk 寫入（每批 ≤ 500 筆），寫到「別名的 index ＋ `_rebuild` 別名的 index」；使用 `version_type=external_gte`，版本號＝讀取 MySQL 的時間（毫秒），版本衝突（較舊的資料）視為成功並略過 |
| `EsRebuildRunner` | 重建任務：建立目標 index（`refresh_interval: -1`）→ 等待寫入目標快取更新 → 從 MySQL 依主鍵分頁讀取並 bulk 寫入 → 恢復 `refresh_interval`、refresh → 原子切換別名 → 刪除舊 index；進度寫入 `es_rebuild_job`；失敗時刪除目標 index 與 `_rebuild` 別名 |
| `EsAdminController` | `ADMIN`：列出 index（別名、實體 index、文件數、是否重建中）、觸發重建、查詢重建任務（[03-api §4](03-api.md#4-通用管理-api各服務都提供由-common-實作)） |
| health | Spring Boot 內建的 `elasticsearch` health indicator（納入 `/actuator/health`，不納入 readiness，因為 ES 不可用時有降級） |

啟用方式：`mkt.es.enabled=true`（audience-service、reach-service）；其他服務不載入 ES 元件。

### 0.4 同步（[ADR-0008](../adr/0008-elasticsearch-read-model-sync.md)）

```mermaid
sequenceDiagram
    autonumber
    participant SVC as 服務（交易）
    participant DB as MySQL
    participant MQ as RocketMQ
    participant C as ES 同步消費端
    participant ES as Elasticsearch

    SVC->>DB: TX: 業務寫入 + outbox(MKT_*_CHANGED {ids[≤500]})
    DB-->>MQ: relay 送出（至少一次）
    MQ->>C: 變更通知
    C->>DB: 依 ids 讀取目前狀態（readAt = 讀取時間）
    C->>ES: bulk index _id=業務 ID, version=readAt, version_type=external_gte
    Note over C,ES: 較舊的讀取結果版本號較小 → 409 → 略過
```

- 事件只帶 ID，不帶內容：消費端一律讀 MySQL 的最新狀態，所以重複消費、亂序都不會讓 ES 倒退（較晚的讀取一定看到較新或相同的已提交資料）。
- MySQL 已不存在的資料（目前沒有實體刪除）：略過。
- ES 不可用：拋出例外讓 RocketMQ 重試（最多 16 次，約 4.5 小時）；之後進 DLQ，可重送或以重建修正。
- 寫入不強制 refresh；同步延遲 ≈ MQ 延遲 ＋ `refresh_interval`（1 秒）。

### 0.5 重建（AUD-016、RCH-029）

```mermaid
sequenceDiagram
    autonumber
    actor AD as ADMIN
    participant R as EsRebuildRunner（持有鎖）
    participant DB as MySQL
    participant ES as Elasticsearch
    participant C as 同步消費端

    AD->>R: POST rebuild
    R->>DB: INSERT es_rebuild_job(RUNNING)
    R->>ES: 建立 <alias>_v1_<ts>（refresh -1）＋別名 <alias>_rebuild
    R->>R: 等待 5 秒（消費端的寫入目標快取更新）
    Note over C,ES: 之後的同步寫入同時寫舊 index 與新 index
    loop 依主鍵分頁，每頁 500
        R->>DB: 讀取一頁（readAt）
        R->>ES: bulk（external_gte，版本＝readAt）
        R->>DB: 更新進度、心跳
    end
    R->>ES: refresh_interval 1s、refresh；原子切換別名；移除 _rebuild；刪除舊 index
    R->>DB: COMPLETED（文件數）
```

- 同一個 index 同時只有一個重建（Redisson 鎖 `mkt:<service>:lock:es-rebuild:<alias>`）；取得鎖時，若有遺留的 `_rebuild` 別名或 `RUNNING` 的任務（上次中斷），先清除並把任務標為 `FAILED`。
- 重建期間查詢仍走舊 index，不中斷；切換別名是單一 `_aliases` 請求，原子完成。

### 0.6 查詢限制

- `from + size ≤ 10,000`；超過時一律 `search_after`（排序欄位＋`_id` 以外的唯一欄位）。
- 大量讀取（快照候選、明細匯出）使用 PIT（`keep_alive` 1 分鐘，每頁續期），完成後關閉。
- 每頁 ≤ 1,000 筆。

---

## 1. `mkt_user_profile`（audience-service，AUD-014）

### 1.1 文件

一位用戶一份文件，`_id` = `userId`。

| 欄位 | 型別 | 來源（mkt_audience） | 說明 |
|---|---|---|---|
| `userId` | `long` | `user_profile.user_id` | 排序與 `search_after` 用 |
| `memberLevel` | `keyword` | `member_level` | |
| `memberLevelRank` | `byte` | 由 `member_level` 計算（NORMAL 0 … PLATINUM 3） | 有序比較（`GT`、`GTE`…） |
| `gender` | `keyword` | `gender` | |
| `birthDate` | `date`（`yyyy-MM-dd`） | `birth_date` | 年齡在查詢時換算成生日區間 |
| `city` | `keyword` | `city` | |
| `registerAt` | `date` | `register_at` | 新客判斷（30 天） |
| `registerDate` | `date`（`yyyy-MM-dd`） | `register_at` 的台北日期 | `register_date` 標籤 |
| `totalOrderCount` | `integer` | `total_order_count` | |
| `tags` | `nested` | `user_tag_value` | `{code: keyword, str: keyword, num: double, bool: boolean, date: date(yyyy-MM-dd)}`，依標籤型別只填一個值欄位 |
| `behaviors` | `nested` | `user_behavior_daily`（近 90 個業務日） | `{type: keyword, date: date(yyyy-MM-dd), count: integer, amount: scaled_float(100)}` |
| `syncedAt` | `date` | 讀取 MySQL 的時間 | 也是 external version |

- 行為只保留近 90 個業務日（PRD AUD-003）；文件每次同步都會重新計算，所以超過 90 天的日子在下一次同步時移除。沒有新事件的用戶，過期的行為日留在文件中，但查詢一律帶日期範圍，不影響結果；定期重建（或下一次事件）會清掉。
- 用戶數 500 萬、平均每人 20 個行為日：約 1 億個 nested 文件，單一 index 可承受；生產環境以 3 個 primary shard 起算（M7）。

### 1.2 變更來源

| MySQL 變更 | 程式位置 | 事件 |
|---|---|---|
| 用戶屬性（註冊、資料變更、全量同步） | `GID_AUDIENCE_USER_EVENT`、`UserSyncService` | `MKT_AUDIENCE_PROFILE_CHANGED {userIds}` |
| 行為聚合、累計訂單數 | `BehaviorService.record` | 同上 |
| 自訂標籤值 | `TagService.writeValues` | 同上（每 500 人一則） |

消費端：`GID_AUDIENCE_ES_SYNC`。

### 1.3 規則樹 → 查詢（[ADR-0009](../adr/0009-rule-tree-to-es-candidate-query.md)）

| 規則節點 | ES 查詢 | 精確 |
|---|---|---|
| `AND` | `bool.filter[子查詢]` | 全部子節點精確時 |
| `OR` | `bool.should[子查詢]`、`minimum_should_match: 1` | 全部子節點精確時 |
| `member_level` EQ／IN／GT／GTE／LT／LTE／BETWEEN | `term`／`terms` `memberLevel`；有序比較用 `range` `memberLevelRank` | ✓ |
| `NE`／`NOT_IN`（任何屬性） | `bool{filter: exists(欄位), must_not: term(s)}`（缺值不成立） | ✓ |
| `gender`、`city` | `term`／`terms` | ✓ |
| `age` | 換算成 `birthDate` 區間（以台北的今天計算：`age ≥ N` ⇔ `birthDate ≤ 今天 − N 年`；小數門檻取整），並排除未來的生日 | ✓ |
| `register_date` BEFORE／AFTER／BETWEEN／WITHIN_LAST_DAYS | `range` `registerDate` | ✓ |
| `is_new_customer` IS_TRUE／IS_FALSE | `registerAt ≥ now − 30 天 AND totalOrderCount = 0`／其否定（`exists registerAt`） | ✓ |
| `total_order_count` | `term`／`range` | ✓ |
| 自訂標籤 | `nested(tags){code = X AND 值條件}`；`NE`／`NOT_IN` 為 `nested(code = X AND must_not 值)` | ✓ |
| 行為：`COUNT` 且等同「窗口內至少一次」（`GTE 1`、`GT 0`） | `nested(behaviors){type, date ≥ 今天 − (N−1)}` | ✓ |
| 行為：`COUNT` 且等同「窗口內沒有」（`EQ 0`、`LT 1`、`LTE 0`） | `must_not nested(...)` | ✓ |
| 行為：其他需要至少一次的條件（例：`COUNT GTE 2`、`SUM GTE 1000`） | `nested(...)`（寬鬆） | ✗ |
| 行為：其他可能在 0 次時成立的條件（例：`COUNT LT 3`、`SUM LTE 100`） | `match_all`（寬鬆） | ✗ |

翻譯邏輯放在 infrastructure 層（`EsRuleQueryTranslator`），domain 只有規則模型；判斷「需要至少一次」的方式是以 0 代入條件：`0` 不符合 ⇒ 符合的人一定有行為。

### 1.4 使用方式

| 用途 | 做法 |
|---|---|
| 靜態快照（AUD-007） | PIT＋`search_after`（排序 `userId` 升冪，每頁 1,000，只取 `userId`）→ 以 MySQL 載入該頁的 `UserFacts` → `RuleEvaluator` 判斷 → 寫成員。ES 失敗時清除已寫入的成員並改用 MySQL 全量掃描重算 |
| 人數預估（AUD-009） | 精確翻譯：`_count`；寬鬆翻譯：`_count` ＝ 候選數 C，再以 `function_score.random_score` 抽 2,000 個候選，用 MySQL 資料精確判斷得到命中率 r，回傳 `round(C × r)`，`exact = false`。ES 不可用時使用 MySQL 抽樣（M3 原有做法） |
| 動態判斷、eligibility | 不使用 ES |

### 1.5 Mapping（`resources/es/mkt_user_profile.json` 摘要）

```json
{
  "settings": { "number_of_shards": 1, "number_of_replicas": 0, "refresh_interval": "1s" },
  "mappings": {
    "_meta": { "version": 1 },
    "dynamic": "strict",
    "properties": {
      "userId": { "type": "long" },
      "memberLevel": { "type": "keyword" },
      "memberLevelRank": { "type": "byte" },
      "gender": { "type": "keyword" },
      "birthDate": { "type": "date", "format": "yyyy-MM-dd" },
      "city": { "type": "keyword" },
      "registerAt": { "type": "date" },
      "registerDate": { "type": "date", "format": "yyyy-MM-dd" },
      "totalOrderCount": { "type": "integer" },
      "tags": { "type": "nested", "dynamic": "strict", "properties": {
        "code": { "type": "keyword" }, "str": { "type": "keyword" }, "num": { "type": "double" },
        "bool": { "type": "boolean" }, "date": { "type": "date", "format": "yyyy-MM-dd" } } },
      "behaviors": { "type": "nested", "dynamic": "strict", "properties": {
        "type": { "type": "keyword" }, "date": { "type": "date", "format": "yyyy-MM-dd" },
        "count": { "type": "integer" }, "amount": { "type": "scaled_float", "scaling_factor": 100 } } },
      "syncedAt": { "type": "date" }
    }
  }
}
```

---

## 2. `mkt_reach_record`（reach-service，RCH-026～029）

### 2.1 文件

一則觸達訊息一份文件，`_id` = `messageId`。

| 欄位 | 型別 | 來源（`reach_message`） |
|---|---|---|
| `messageId`、`taskId`、`executionId`、`userId` | `long` | 同名欄位 |
| `channel`、`status`、`skipReason` | `keyword` | |
| `statusRank` | `byte` | |
| `failReason` | `keyword`（`ignore_above: 256`） | |
| `planSendAt`、`sentAt`、`deliveredAt`、`openedAt`、`clickedAt`、`createdAt` | `date` | |
| `sendDate` | `date`（`yyyy-MM-dd`） | `plan_send_at` 的台北日期（依業務日彙總） |
| `converted` | `boolean` | M5 |
| `conversionAmount` | `scaled_float`（100） | M5，`reach_conversion` 金額合計 |
| `syncedAt` | `date` | external version |

### 2.2 變更來源

| MySQL 變更 | 事件 |
|---|---|
| 分片處理完成（建立訊息、發送結果） | 分片完成的交易內寫一則 `MKT_REACH_RECORD_CHANGED {messageIds[≤500]}` |
| 單則訊息狀態變更（重試、回執、開啟、點擊、取消、轉換） | 同一交易內寫 `MKT_REACH_RECORD_CHANGED {messageIds}` |

消費端：`GID_REACH_ES_SYNC`。

### 2.3 使用方式

| 用途 | 做法 |
|---|---|
| 明細查詢（RCH-027） | `bool.filter`：`taskId`、`userId`、`channel`、`status`、`skipReason`、`createdAt` 區間；排序 `createdAt desc, messageId desc`；`search_after` 分頁（游標為兩個排序值） |
| 任務訊息列表（RCH-011） | 同上，固定 `taskId` |
| 成效彙總（RCH-028，M5） | `filter` 任務／通道／日期 → `terms(channel)` 或 `date_histogram(sendDate, 1d)` → `filter` 子彙總計算 sent（`exists sentAt`）、delivered、opened、clicked、converted 與 `sum(conversionAmount)` |
| ES 不可用 | 明細改查 MySQL（只支援 `taskId`＋`status`／`skipReason`／`userId` 與 id 游標）；彙總改用 MySQL `GROUP BY` |

### 2.4 Mapping 摘要

```json
{
  "settings": { "number_of_shards": 1, "number_of_replicas": 0, "refresh_interval": "1s" },
  "mappings": {
    "_meta": { "version": 1 },
    "dynamic": "strict",
    "properties": {
      "messageId": { "type": "long" }, "taskId": { "type": "long" }, "executionId": { "type": "long" },
      "userId": { "type": "long" }, "channel": { "type": "keyword" }, "status": { "type": "keyword" },
      "statusRank": { "type": "byte" }, "skipReason": { "type": "keyword" },
      "failReason": { "type": "keyword", "ignore_above": 256 },
      "planSendAt": { "type": "date" }, "sentAt": { "type": "date" }, "deliveredAt": { "type": "date" },
      "openedAt": { "type": "date" }, "clickedAt": { "type": "date" }, "createdAt": { "type": "date" },
      "sendDate": { "type": "date", "format": "yyyy-MM-dd" },
      "converted": { "type": "boolean" }, "conversionAmount": { "type": "scaled_float", "scaling_factor": 100 },
      "syncedAt": { "type": "date" }
    }
  }
}
```

---

## 3. `mkt_participation`（campaign-service，CMP-312，P1 延後）

本期不建立（PRD Q16）。若之後實作：一筆參與記錄一份文件（`_id` = `participationId`），由 `GID_CAMPAIGN_PERSIST` 落庫交易內的 outbox 事件同步，沿用本文件的共用元件。

---

## 4. 容量與記憶體【假設】

| Index | 本機文件數 | 本機大小 | 生產（年） |
|---|---|---|---|
| `mkt_user_profile` | 10 萬（＋約 200 萬個 nested 行為日） | ~150 MB | 500 萬用戶，~8 GB |
| `mkt_reach_record` | 10–50 萬 | ~100 MB | 保留 90 天約 1.5 億則，~40 GB（之後以 ILM 或依月分 index，P2） |

本機與測試的 ES heap 為 512 MB（PRD R11）。
