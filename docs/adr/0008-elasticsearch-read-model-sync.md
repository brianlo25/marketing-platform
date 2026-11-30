# ADR-0008：Elasticsearch 讀取模型以「Outbox 通知＋消費端回讀 MySQL」同步，外部版本號防止亂序

- 狀態：已接受（2026-11-28）
- 日期：2026-11-28

## 背景

CLAUDE.md 6.7 加入 Elasticsearch 作為查詢與分析的讀取模型（`mkt_user_profile`、`mkt_reach_record`）。要求：

1. MySQL 寫入成功後，透過 RocketMQ 事件由 consumer 寫入 ES；以業務 ID 作為 `_id` upsert，重複消費冪等；禁止在 DB 交易內寫 ES。
2. 實體 index 帶版本，程式只透過別名讀寫；mapping 變更時建新版 → reindex → 切換別名。
3. 每個 index 都能從 MySQL 全量重建，並有管理 API。

需要決定：事件帶什麼內容、亂序與重複如何處理、重建期間的變更如何不遺失。

## 選項

### 事件內容

| 選項 | 優點 | 缺點 |
|---|---|---|
| A. 事件帶完整文件內容 | 消費端不需要讀 DB | 一份用戶文件由屬性、標籤、行為多處拼成，每個寫入點都要組完整文件；亂序時舊內容會覆蓋新內容，需要另外的版本欄位 |
| B. 事件只帶業務 ID，消費端讀 MySQL 的目前狀態後寫入 | 寫入點只需要寫一行 outbox；文件組裝集中在一處；重複消費自然冪等 | 消費端多一次 DB 讀取（批次讀取，可接受） |

### 亂序

| 選項 | 說明 |
|---|---|
| a. 不處理 | 兩個消費端同時處理同一用戶時，較早讀取的結果可能較晚寫入，覆蓋較新的資料，直到下一次變更才修正 |
| b. ES external version ＝ 讀取 MySQL 的時間（毫秒），`version_type=external_gte` | 較晚的讀取一定看到較新（或相同）的已提交資料，版本號也較大；較舊的寫入被 ES 拒絕（409），視為成功 |

### 重建期間的變更

| 選項 | 說明 |
|---|---|
| i. 重建完成後重放期間的事件 | 需要記錄期間的事件，複雜 |
| ii. 雙寫：重建開始時建立 `<alias>_rebuild` 別名，同步消費端寫入「別名的 index ＋ `_rebuild` 的 index」 | 期間的變更直接進新 index；搭配 external version，重建的批次寫入與同步寫入誰先誰後都不會讓資料倒退 |

## 決定

採用 **B ＋ b ＋ ii**：

1. 業務交易內寫入 outbox 事件（`MKT_AUDIENCE_PROFILE_CHANGED {userIds}`、`MKT_REACH_RECORD_CHANGED {messageIds}`，每則最多 500 個 ID），沿用 ADR-0001 的 relay。
2. 同步消費端（`GID_AUDIENCE_ES_SYNC`、`GID_REACH_ES_SYNC`）批次讀取 MySQL，組成完整文件，以 bulk `index` 寫入，`_id` 為業務 ID，`version` 為讀取時間、`version_type=external_gte`；409 版本衝突略過。
3. 寫入目標＝別名的 index ＋ `_rebuild` 別名的 index（本地快取 5 秒）；重建在建立 `_rebuild` 別名後等待 5 秒才開始讀 MySQL，所以快取尚未更新時漏寫新 index 的變更，一定會被之後的重建讀取涵蓋。
4. Index 生命週期由 marketing-common 的 `EsIndexManager` 處理（[06-es-index §0.3](../design/06-es-index.md#03-共用元件marketing-common-es-套件plt-013)）：啟動時 `ensure`、mapping 版本升級時 `_reindex` 後原子切換別名、重建完成時原子切換別名；需要互斥的步驟以 Redisson 鎖保護。
5. 重建：依主鍵分頁讀 MySQL，bulk 寫入（每批 500，重建期間 `refresh_interval: -1`），進度記錄在各服務的 `es_rebuild_job` 表。

## 後果

- 寫入點只多一行 outbox，與既有的交易保證（ADR-0001）一致；ES 不可用時事件留在 MQ 重試，不影響業務交易。
- ES 是最終一致：延遲＝relay（通常即時）＋MQ＋`refresh_interval`。強一致的判斷不使用 ES（PRD 6.20 規則 7）。
- 版本號依賴各副本的時鐘：時鐘偏差小於兩次讀取的間隔時才能完全避免亂序覆蓋；偏差造成的短暫不一致會在下一次變更或重建時修正（PRD R10）。
- 行為事件量大時，每個事件都會觸發一次用戶文件重寫；本期接受。若成為瓶頸，可在消費端合併同一用戶的連續事件（同一批 MQ 訊息內去重），不影響正確性。
- 每個使用 ES 的服務 schema 都要有 `es_rebuild_job` 表。

## 實作補充（2026-11-30）

- **重建開始前的等待是 6 秒，不是決定第 3 點寫的 5 秒**：`EsProperties.rebuildStartDelay` 預設 6 秒，寫入目標快取 `writeTargetCacheTtl` 預設 5 秒。第 3 點的正確性條件是「等待時間 ≥ 快取 TTL」：等到所有副本的快取都已過期、開始同時寫入 `_rebuild` 的 index 之後，才讀取 MySQL。等待時間剛好等於 TTL 時，快取在邊界時刻仍可能有效，所以多留 1 秒餘裕。兩個值都可設定，調整 TTL 時必須同時保持 `rebuildStartDelay > writeTargetCacheTtl`。

