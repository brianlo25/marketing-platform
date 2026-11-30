# 03 API 設計

| 項目 | 內容 |
|---|---|
| 對應 PRD | v1.1 |
| 狀態 | 已確認（2026-11-27） |
| 規格來源 | 實作後以各服務 springdoc OpenAPI（`/v3/api-docs`、`/swagger-ui.html`）為準；本文件描述介面契約與設計決策 |

## 0. 共通約定

### 0.1 路徑與路由

| 前綴 | 對象 | 鑑權 | 經過 Gateway |
|---|---|---|---|
| `/api/v1/admin/**` | 營運、審核主管、系統管理員 | admin JWT＋服務內角色檢查 | 是 |
| `/api/v1/app/**` | 終端用戶 | app JWT | 是 |
| `/internal/v1/**` | 服務間 Feign 呼叫 | 叢集內部流量（不對外） | **否**（Gateway 回 404） |
| `/mock/v1/**` | demo／測試腳本操作 mock-service | 無 | 只在 local 環境 |
| `/console/**` | 簡易營運後台的靜態頁（PLT-014，ADR-0011）；`/console` 轉址到 `/console/index.html` | 頁面不需要；頁面呼叫的 API 依上列規則鑑權 | Gateway 自己提供（不轉發） |

**Gateway 路由表**

| 路徑 | 目的服務 |
|---|---|
| `/api/v1/admin/campaigns/**`、`/api/v1/admin/blacklist/**`、`/api/v1/admin/reconcile-reports/**`、`/api/v1/admin/coupons/**`、`/api/v1/admin/campaign-settings/**` | campaign-service |
| `/api/v1/app/campaigns/**`、`/api/v1/app/participations/**`、`/api/v1/app/coupons/**` | campaign-service |
| `/api/v1/admin/tags/**`、`/api/v1/admin/audiences/**`、`/api/v1/admin/snapshots/**`、`/api/v1/admin/users/**` | audience-service |
| `/api/v1/admin/templates/**`、`/api/v1/admin/reach-tasks/**`、`/api/v1/admin/reach-records/**`、`/api/v1/admin/reach-settings/**`、`/api/v1/admin/frequency/**` | reach-service |
| `/api/v1/app/inbox/**`、`/api/v1/app/reach/**` | reach-service |
| `/api/v1/admin/dlq/{service}/**`、`/api/v1/admin/audit-logs/{service}/**`、`/api/v1/admin/es/{service}/**` | 依 `{service}`（`campaign`／`audience`／`reach`）轉到對應服務，並改寫為 `/api/v1/admin/dlq/**`、`/api/v1/admin/audit-logs/**`、`/api/v1/admin/es/**` |
| `/mock/**`（local） | mock-service |

**Gateway 的拒絕回應**（統一 `ApiResponse` 格式並帶 `traceId`）：沒有或無效的 token、用錯類型的 token → 401（`90001`）；`/internal/**` → 404（`90003`）；超過限流 → 429（`90005`，`Retry-After: 1`）。角色不足由服務回傳 403（`90002`）。

**Gateway 限流**（`mkt.gateway.rate-limits`，每秒固定視窗）

| 規則 | 路徑 | 維度 | 上限 | 依據 |
|---|---|---|---|---|
| `participation-ip` | `POST /api/v1/app/campaigns/*/participations` | IP | 20／秒 | CMP-402 |
| `app-ip` | `/api/v1/app/**` | IP | 200／秒 | PLT-005【假設】 |
| `app-user` | `/api/v1/app/**` | 用戶 | 20／秒 | PLT-005【假設】 |
| `admin` | `/api/v1/admin/**` | 管理者 | 50／秒 | PLT-005【假設】 |

### 0.2 Header

| Header | 方向 | 說明 |
|---|---|---|
| `Authorization: Bearer <jwt>` | 客戶端 → Gateway | |
| `Idempotency-Key` | 客戶端 → 服務 | 8–64 字元 `[A-Za-z0-9-]`。參與 API **必填**；其他建立類 API 選填（見 0.5） |
| `X-User-Id`、`X-Device-Id`、`X-Client-Ip`、`X-Admin-Id`、`X-Admin-Role` | Gateway → 服務 | Gateway 注入；客戶端送來的同名 header 會被移除 |
| `traceparent` | 雙向 | W3C Trace Context |

### 0.3 回應格式

```json
{
  "code": 0,
  "message": "OK",
  "data": { },
  "traceId": "6f1c0b3a9e2d4c1f8a7b6c5d4e3f2a1b"
}
```

- `code = 0` 代表成功；其他值見第 6 節。HTTP status 與錯誤碼一起表達錯誤類別（見第 6 節對照）。
- 驗證錯誤的 `data` 為欄位錯誤清單：`[{"field":"prizes[0].stockTotal","message":"must be greater than or equal to 1"}]`。
- ID（Snowflake）在 JSON 中一律為字串；時間為 ISO-8601 並帶偏移（輸出統一 `+08:00`）；金額為 number（兩位小數）。

### 0.4 分頁

| 類型 | 參數 | 回應 `data` |
|---|---|---|
| 頁碼分頁（管理端列表） | `page`（≥1，預設 1）、`size`（1–100，預設 20） | `{ "items": [], "total": 123, "page": 1, "size": 20 }` |
| 游標分頁（大量資料） | `cursor`（第一頁不帶）、`size`（1–1000，預設 100） | `{ "items": [], "nextCursor": "1234567890" }`；`nextCursor = null` 代表沒有下一頁 |

### 0.5 冪等

| API | 機制 |
|---|---|
| 參與 `POST /app/campaigns/{id}/participations` | `Idempotency-Key` 必填；Redis（24h）＋DB `uk_user_idem` |
| 管理端建立類 API（建立活動、人群、模板、任務、快照） | `Idempotency-Key` 選填；有帶時以 Redis `mkt:<service>:idem-admin:{adminId}:{key}` 保存回應 24 小時 |
| 狀態轉換 API（submit、approve、schedule…） | 天然冪等：重複呼叫時，若已是目標狀態且由同一動作造成，回傳目前狀態；否則回傳 `STATUS_INVALID` |
| 開啟／點擊回報 | 天然冪等（狀態只進不退） |

### 0.6 角色

下表「角色」欄位代表最低角色，包含關係 `ADMIN ⊇ APPROVER ⊇ OPERATOR`。

---

## 1. campaign-service

### 1.1 管理端：活動

| 方法 | 路徑 | 角色 | 說明 | PRD |
|---|---|---|---|---|
| POST | `/api/v1/admin/campaigns` | OPERATOR | 建立草稿 | CMP-001 |
| PUT | `/api/v1/admin/campaigns/{id}` | OPERATOR | 編輯草稿（整份替換，帶 `version`） | CMP-001 |
| GET | `/api/v1/admin/campaigns/{id}` | OPERATOR | 詳情（含獎品、Redis 即時剩餘庫存） | CMP-001 |
| GET | `/api/v1/admin/campaigns` | OPERATOR | 列表：`status`、`playType`、`startFrom`、`startTo`、`keyword`、分頁 | CMP-002 |
| DELETE | `/api/v1/admin/campaigns/{id}` | OPERATOR | 軟刪除（只限 DRAFT） | CMP-001 |
| POST | `/api/v1/admin/campaigns/{id}/submit` | OPERATOR | 提交審核（驗證失敗回傳 `10004` 與違規清單） | CMP-003 |
| POST | `/api/v1/admin/campaigns/{id}/withdraw` | OPERATOR（提交者） | 撤回 | CMP-004 |
| POST | `/api/v1/admin/campaigns/{id}/approve` | APPROVER | 核准（禁止自審） | CMP-003、005 |
| POST | `/api/v1/admin/campaigns/{id}/reject` | APPROVER | 駁回，body `{reason}` | CMP-003 |
| POST | `/api/v1/admin/campaigns/{id}/offline` | APPROVER | 下線，body `{reason}` | CMP-007 |
| POST | `/api/v1/admin/campaigns/{id}/preheat` | ADMIN | 手動重新預熱（PUBLISHED／RUNNING） | CMP-008 |
| POST | `/api/v1/admin/campaigns/{id}/prizes/{prizeId}/stock-increase` | APPROVER | 追加庫存，body `{delta, version}` | CMP-011 |
| POST | `/api/v1/admin/campaigns/{id}/extend` | APPROVER | 延後結束時間，body `{endAt, version}` | CMP-012 |
| GET | `/api/v1/admin/campaigns/{id}/status-logs` | OPERATOR | 狀態變更歷程 | CMP-009 |
| GET | `/api/v1/admin/campaigns/{id}/participations` | OPERATOR | 參與記錄：`userId`、`result`、`from`、`to`、分頁 | CMP-307 |
| GET | `/api/v1/admin/campaigns/{id}/stats` | OPERATOR | 成效統計 | CMP-310 |
| POST | `/api/v1/admin/campaigns/{id}/reconcile` | ADMIN | 手動觸發對帳 | CMP-305 |
| GET | `/api/v1/admin/reconcile-reports` | ADMIN | `campaignId`、`status`、分頁 | CMP-305 |
| GET | `/api/v1/admin/coupons` | OPERATOR | 用戶券查詢：`userId`、`campaignId`、`status` | — |
| GET/PUT | `/api/v1/admin/campaign-settings/{key}` | ADMIN | 系統參數（免運成本上限、用戶級限流） | 6.4、6.8 |

**建立活動 request**

```json
{
  "name": "雙 11 新客 100 元券",
  "description": "新客限定",
  "playType": "COUPON_CLAIM",
  "startAt": "2026-11-11T10:00:00+08:00",
  "endAt": "2026-11-11T23:59:59+08:00",
  "budgetAmount": 10000.00,
  "eligibility": {
    "minMemberLevel": null,
    "newCustomerOnly": true,
    "audienceId": "1855000000000000001"
  },
  "limits": { "total": 1, "daily": null },
  "mutexGroup": null,
  "prizes": [
    {
      "name": "100 元折價券",
      "probabilityBp": null,
      "stockTotal": 100,
      "coupon": {
        "type": "FIXED_AMOUNT",
        "faceValue": 100.00,
        "discountPercent": null,
        "minSpend": 500.00,
        "maxDiscount": null,
        "validity": { "type": "RELATIVE", "days": 7 }
      }
    }
  ]
}
```

- 草稿階段只做格式驗證（Jakarta Validation）：必填只有 `name`、`playType`，其他欄位可以先不填；PRD 6.1 的業務驗證（必填齊全、時間、獎品數量與機率、券規格、預算）在 `submit` 執行，一次回傳全部違規項目（`10004`，`data` 為 `[{field, message}]`）。
- `PUT` 需帶 `version`；版本不符回傳 `90006`。
- 有人群門檻時，`submit` 先呼叫 audience 鎖定引用（交易外，timeout 1s／2s＋熔斷）：audience 拒絕（人群不存在 `20010`、已停用 `20011`、STATIC 沒有完成的快照 `20021`）→ `10004`，違規欄位 `eligibility.audienceId`，訊息帶 audience 的錯誤碼；audience 無法連線或逾時 → `10010`（503，可重試）。活動結束、下線或草稿刪除時釋放引用（盡力而為）。
- 狀態變更 API（submit、withdraw、approve、reject、offline、preheat）回傳 `{id, status, preheatStatus, version}`。核准後立即預熱，預熱失敗不影響核准結果（`preheatStatus = FAILED`，排程重試）。
- 列表項目為摘要：`{id, name, playType, status, startAt, endAt, preheatStatus, prizeCount, createdBy, createdAt, updatedAt, version}`。
- 詳情中的 Long 欄位（ID、`remainingRealtime`）與其他 API 一樣以字串輸出。
- `validity` 為 `{ "type": "FIXED", "from": "...", "to": "..." }` 或 `{ "type": "RELATIVE", "days": 7 }`。

**活動成效 `GET /stats` response `data`**

```json
{
  "campaignId": "1855...",
  "participantCount": 812,
  "participationCount": 950,
  "winCount": 100,
  "issuedCount": 100,
  "redeemedCount": 23,
  "redemptionRate": 0.23,
  "budgetUsed": 10000.00,
  "budgetRemaining": 0.00,
  "prizes": [
    { "prizeId": "1855...", "name": "100 元折價券", "stockTotal": 100, "issued": 100, "remainingRealtime": 0, "redeemed": 23 }
  ],
  "asOf": "2026-11-11T10:05:00+08:00"
}
```

### 1.2 管理端：黑名單

| 方法 | 路徑 | 角色 | 說明 |
|---|---|---|---|
| POST | `/api/v1/admin/blacklist` | ADMIN | `{type, value, reason, expireAt?}`；已存在則更新原因與到期時間 |
| DELETE | `/api/v1/admin/blacklist/{id}` | ADMIN | 移除 |
| GET | `/api/v1/admin/blacklist` | ADMIN | `type`、`value`、分頁 |

### 1.3 用戶端

| 方法 | 路徑 | 說明 | PRD |
|---|---|---|---|
| GET | `/api/v1/app/campaigns/{id}` | 活動資訊（名稱、時間、玩法、獎品名稱、是否還有庫存）＋我的剩餘次數 | — |
| POST | `/api/v1/app/campaigns/{id}/participations` | 參與（`Idempotency-Key` 必填，無 body） | CMP-301 |
| GET | `/api/v1/app/participations` | 我的參與記錄：`campaignId`、游標分頁 | CMP-306 |
| GET | `/api/v1/app/coupons` | 我的券包：`status`（預設 AVAILABLE）、游標分頁 | CMP-306 |

**參與 response**

成功（HTTP 200）：

```json
{
  "code": 0, "message": "OK", "traceId": "…",
  "data": {
    "participationId": "1855123456789012345",
    "result": "WIN",
    "prize": { "prizeId": "1855…", "name": "100 元折價券", "couponType": "FIXED_AMOUNT" },
    "remainingTotal": 0,
    "remainingToday": null,
    "rewardStatus": "PENDING"
  }
}
```

- 抽獎未中獎：`result = "MISS"`、`prize = null`（HTTP 200）。
- 被拒絕：HTTP 409／403／429，`code` 為 11xxx（見 6.2）。
- 同一 `Idempotency-Key` 重送：回傳第一次的完整結果；第一次還在處理中：HTTP 409、`11013`。
- `rewardStatus`：券非同步入券包，客戶端可輪詢券包（PRD：P99 ≤ 5 秒）。
- 沒有 `X-User-Id`：401（90001）；沒有 `Idempotency-Key`：400（11012）；格式不符：400（90008）。
- 保存給同一 `Idempotency-Key` 重放的結果：WIN、MISS，以及黑名單、門檻不符、互斥、超過限額、已搶完、預算用完；**不保存**（可用同一個 key 重試）：活動未開始／已結束（11001）、限流（11003）、門檻服務不可用（11014）、系統忙碌（11015）。

**活動資訊 `GET /app/campaigns/{id}` response `data`**：`{id, name, description, playType, status, startAt, endAt, prizes: [{prizeId, name, couponType, probabilityBp, available}], remainingTotal, remainingToday}`（只顯示已發布之後的活動；`available` 為 Redis 是否還有庫存）。

**券包 `GET /app/coupons`**：`status` 預設 `AVAILABLE`（只含仍在有效期內的券）；`EXPIRED` 也包含已過期但排程尚未更新的券；回應中的 `status` 一律為依當下時間判斷的狀態。

**管理端補充**

- `POST /campaigns/{id}/reconcile` 回傳對帳報告 `{journalChecked, journalRepaired, journalReverted, prizeDiffs[{prizeId, redisIssued, dbIssued, pending, action}], budgetDiff, userCountFixed, status}`；活動未預熱時 `data = null`；同一活動對帳進行中回傳 409（90009）。
- `stock-increase`、`extend` 只限 RUNNING；成功回傳 `{id, status, preheatStatus, version}`。
- `campaign-settings/{key}`：`free_shipping_cost`（> 0，最多兩位小數）、`participation_user_qps`（1–100）；回應 `{key, value, isDefault}`；不認得的 key 或值不合法回傳 13002。

### 1.4 對內（Feign）

| 方法 | 路徑 | 呼叫方 | 說明 |
|---|---|---|---|
| GET | `/internal/v1/campaigns/{id}/brief` | reach | `{id, name, status, startAt, endAt}`；建立觸達任務時驗證轉換目標活動 |

---

## 2. audience-service

### 2.1 管理端：標籤

| 方法 | 路徑 | 角色 | 說明 | PRD |
|---|---|---|---|---|
| GET | `/api/v1/admin/tags` | OPERATOR | 列表：`category`、`status` | AUD-001 |
| GET | `/api/v1/admin/tags/{code}` | OPERATOR | 詳情（含可用運算子） | AUD-001 |
| POST | `/api/v1/admin/tags` | ADMIN | 建立自訂屬性標籤（`source = CUSTOM`） | AUD-001 |
| PUT | `/api/v1/admin/tags/{code}` | ADMIN | 修改名稱、描述、ENUM 可選值（只能新增）、狀態；內建標籤只能改名稱與描述 | AUD-001 |
| PUT | `/api/v1/admin/tags/{code}/values` | ADMIN | 批次寫入自訂標籤值：`[{userId, value}]`，每批 ≤ 1,000 | AUD-001 |
| GET | `/api/v1/admin/users/{userId}/tags` | OPERATOR | 用戶所有標籤值＋近 30 天行為統計 | AUD-011 |
| POST | `/api/v1/admin/users/sync` | ADMIN | 觸發全量同步，回傳 `jobId` | AUD-002 |
| GET | `/api/v1/admin/users/sync/{jobId}` | ADMIN | 同步進度 | AUD-002 |

### 2.2 管理端：人群、版本、快照

| 方法 | 路徑 | 角色 | 說明 | PRD |
|---|---|---|---|---|
| POST | `/api/v1/admin/audiences` | OPERATOR | 建立人群（產生 v1） | AUD-005 |
| PUT | `/api/v1/admin/audiences/{id}` | OPERATOR | 修改名稱、描述；帶 `ruleTree` 時產生新版本 | AUD-005、006 |
| GET | `/api/v1/admin/audiences/{id}` | OPERATOR | 詳情（目前版本規則、最新快照、引用數） | AUD-005 |
| GET | `/api/v1/admin/audiences` | OPERATOR | 列表：`type`、`status`、`keyword`、分頁 | AUD-005 |
| POST | `/api/v1/admin/audiences/{id}/disable` | OPERATOR | 停用 | 6.9.4 |
| POST | `/api/v1/admin/audiences/{id}/enable` | OPERATOR | 啟用 | 6.9.4 |
| DELETE | `/api/v1/admin/audiences/{id}` | OPERATOR | 刪除（有引用時回 `20012`） | 6.9.4 |
| GET | `/api/v1/admin/audiences/{id}/versions` | OPERATOR | 版本歷史 | AUD-006 |
| GET | `/api/v1/admin/audiences/{id}/versions/{versionNo}` | OPERATOR | 該版本規則樹 | AUD-006 |
| GET | `/api/v1/admin/audiences/{id}/references` | OPERATOR | 被哪些活動、任務引用 | 6.9.4 |
| POST | `/api/v1/admin/audiences/estimate` | OPERATOR | body `{ruleTree}`，不需儲存；回傳 `{estimatedCount, exact, source, candidateCount, sampleSize, elapsedMs}` | AUD-009 |
| POST | `/api/v1/admin/audiences/import` | OPERATOR | multipart：`name`、`file`（CSV，一行一個 userId，≤ 10 萬行）；建立 STATIC 人群並直接產生快照 | AUD-010 |
| POST | `/api/v1/admin/audiences/{id}/snapshots` | OPERATOR | 產生快照（STATIC），回傳 `snapshotId`（非同步） | AUD-007 |
| GET | `/api/v1/admin/audiences/{id}/snapshots` | OPERATOR | 快照列表 | AUD-007 |
| GET | `/api/v1/admin/snapshots/{snapshotId}` | OPERATOR | 快照狀態與進度 | AUD-007 |
| GET | `/api/v1/admin/snapshots/{snapshotId}/members` | OPERATOR | 成員，游標分頁 | AUD-007 |
| POST | `/api/v1/admin/audiences/{id}/match` | OPERATOR | 除錯用：`{userIds[≤100], versionNo?, snapshotId?}` | AUD-008 |

**人數預估**（PRD 6.9.7、ADR-0009）：`source = ES` 時，規則可精確轉成 ES 查詢則回傳 `_count`（`exact = true`）；否則 `candidateCount` 為 ES 候選數：候選 ≤ 10,000 時全部以 MySQL 資料精確判斷（`exact = true`），超過時隨機抽 2,000 個候選，`estimatedCount = round(candidateCount × 命中率)`（`exact = false`）。ES 不可用時 `source = MYSQL`：10 萬人規模以全量計算（`exact = true`）；用戶數超過 20 萬時以 `MOD(user_id, k)` 抽樣約 2 萬人推估（`exact = false`）。`estimatedCount`、`candidateCount` 是 long，依共通約定以字串輸出。

**其他說明**

- 建立人群、匯入、建立快照支援選填的 `Idempotency-Key`（0.5）。
- 詳情回傳 `{audience, ruleTree, latestSnapshot, activeReferences}`；`ruleTree` 省略沒有值的欄位。修改只帶 `name`／`description` 時不產生新版本。
- 快照回傳 `{id, audienceId, versionNo, purpose, status, totalCount, scannedUsers, errorMessage, startedAt, finishedAt, expireAt, createdBy, createdAt}`；建立後為 `PENDING`，排程每 5 秒取出計算。只有 STATIC、`RULE` 來源且啟用中的人群可手動建立快照（`20014`／`20011`）。
- 匯入：CSV 一行一個 userId，可有 `userId` 標題列，空行略過、重複只算一次；不合法的行回 `20030`，`data` 為前 20 個 `[{field: "line N", message}]`；超過 10 萬行回 `20031`；檔案上限 4 MB。匯入的人群沒有規則，修改規則回 `20014`。
- 標籤：`PUT /tags/{code}` 是可編輯欄位的整體替換（`name` 必填）；ENUM 選項只能在尾端新增（舊選項順序不變，否則 `90000`）。`PUT /tags/{code}/values` 的 body 為陣列 `[{userId, value}]`，`value = null` 代表刪除該用戶的值；型別不符回 `20005`，`data` 為 `[{field: "values[i].value", message}]`；只有 `CUSTOM` 標籤可寫入（`20004`）。
- `GET /users/{userId}/tags`：`{userId, profileUpdatedAt, tags: {code: value}, behaviorDays: 30, behavior: [{eventType, count, amount}]}`，日期為 `yyyy-MM-dd`，沒有值的標籤不列出。
- 全量同步：回傳 `{id, status, cursor, syncedCount, errorMessage, startedAt, finishedAt}`；排程每 5 秒執行，每頁 500 人，失敗的頁重試 3 次後任務 `FAILED`。

### 2.3 規則樹格式

```json
{
  "type": "AND",
  "children": [
    { "type": "ATTRIBUTE", "tag": "member_level", "operator": "GTE", "value": "GOLD" },
    {
      "type": "OR",
      "children": [
        { "type": "ATTRIBUTE", "tag": "city", "operator": "IN", "values": ["台北市", "新北市"] }
      ]
    },
    { "type": "BEHAVIOR", "eventType": "CART_ADD", "windowDays": 30, "aggregation": "COUNT", "operator": "GTE", "value": 1 },
    { "type": "BEHAVIOR", "eventType": "ORDER_PAID", "windowDays": 30, "aggregation": "COUNT", "operator": "EQ", "value": 0 }
  ]
}
```

| 欄位 | 規則 |
|---|---|
| `type` | `AND`、`OR`（有 `children`，至少 1 個）；`ATTRIBUTE`、`BEHAVIOR`（葉節點） |
| `value` / `values` | `IN`、`NOT_IN` 用 `values`；`BETWEEN` 用 `values: [from, to]`（含端點）；`IS_TRUE`、`IS_FALSE` 不需要值；其他用 `value` |
| `windowDays` | 1–90；「近 N 天」＝今天（Asia/Taipei）往前共 N 個業務日，含今天 |
| `aggregation` | `COUNT`、`SUM`（只有 `ORDER_PAID` 可用 `SUM`，加總金額） |
| 限制 | 深度 ≤ 5（含葉節點）、葉節點 ≤ 30；標籤必須存在且為 ACTIVE（已儲存的版本在標籤停用後仍照常判斷）；運算子必須符合型別（PRD 6.9.2）；`IN`／`NOT_IN` 最多 100 個值 |
| `WITHIN_LAST_DAYS` | `value` 為 1–36,500 的整數；「近 N 天」同樣含今天 |
| 缺值 | 屬性沒有值時條件不成立（含 `NE`、`NOT_IN`）；沒有行為資料的日子視為 0（PRD 6.9.6 規則 4） |

驗證失敗回傳 `20003`，`data` 為節點路徑與原因（一次回傳全部）：`[{"path":"children[1].children[0]","message":"operator GT not allowed for STRING"}]`；根節點的路徑為 `$`。

### 2.4 對內（Feign）

| 方法 | 路徑 | 呼叫方 | 說明 |
|---|---|---|---|
| POST | `/internal/v1/eligibility/check` | campaign | 參與門檻判斷（一次呼叫完成等級、新客、人群） |
| POST | `/internal/v1/audiences/{id}/references` | campaign、reach | 鎖定引用：body `{refType, refId}`；回傳 `{audienceType, versionNo, snapshotId}`。STATIC 鎖最新 COMPLETED 快照，DYNAMIC 鎖目前版本；重複呼叫為 upsert |
| DELETE | `/internal/v1/audiences/{id}/references/{refType}/{refId}` | campaign、reach | 釋放引用 |
| POST | `/internal/v1/audiences/match` | reach | `{audienceId, versionNo?, snapshotId?, userIds[≤100]}` → `{matchedUserIds}` |
| POST | `/internal/v1/snapshots` | reach | DYNAMIC 人群任務執行時建立一次性快照：`{audienceId, versionNo, purpose: "TASK"}` → `{snapshotId}` |
| GET | `/internal/v1/snapshots/{snapshotId}` | reach | `{status, totalCount}` |
| GET | `/internal/v1/snapshots/{snapshotId}/members` | reach | 游標分頁，`size` ≤ 1,000 |

**eligibility request／response**

```json
// request
{ "userId": "1855…", "minMemberLevel": "GOLD", "newCustomerOnly": true,
  "audience": { "audienceId": "1855…", "versionNo": null, "snapshotId": "1856…" } }
// response data
{ "eligible": false, "failedRule": "NEW_CUSTOMER" }   // MEMBER_LEVEL | NEW_CUSTOMER | AUDIENCE | USER_NOT_FOUND
```

判斷順序：用戶是否存在 → 會員等級 → 新客 → 人群（PRD 6.2 第 5 步）。前三項使用 `user_profile`（Redis 快取 60 秒，屬性事件或付款訂單到達時清除）；人群依活動鎖定的版本（DYNAMIC，即時判斷）或快照（STATIC，查 `uk_snapshot_user`），結果快取 60 秒。人群不存在等錯誤回傳對應的 2xxxx，campaign 端一律 fail-closed（11014）。

**match**：`versionNo` 與 `snapshotId` 擇一；都不帶時 DYNAMIC 用目前版本、STATIC 用最新快照。`userIds` 1–100 人（`20031`）。

**快照**：`POST /internal/v1/snapshots` 只接受 DYNAMIC 人群（`20014`），`versionNo` 省略時用目前版本；停用的人群仍可建立（既有引用繼續可用）。成員 API 的 `items` 為 userId 字串陣列，`nextCursor` 為最後一個 userId；快照不是 `COMPLETED` 時回 `20021`。

---

## 3. reach-service

### 3.1 管理端：模板

| 方法 | 路徑 | 角色 | 說明 | PRD |
|---|---|---|---|---|
| POST | `/api/v1/admin/templates` | OPERATOR | 建立 | RCH-001 |
| PUT | `/api/v1/admin/templates/{id}` | OPERATOR | 修改（被進行中的任務引用時不可改，回 `30004`） | RCH-001 |
| GET | `/api/v1/admin/templates/{id}` | OPERATOR | | RCH-001 |
| GET | `/api/v1/admin/templates` | OPERATOR | `channel`、`keyword`、分頁 | RCH-001 |
| DELETE | `/api/v1/admin/templates/{id}` | OPERATOR | 軟刪除 | RCH-001 |
| POST | `/api/v1/admin/templates/{id}/preview` | OPERATOR | body `{variables: {...}}` → 替換後的 `title`、`content`、`link`、`missingVariables` | RCH-002 |

**模板變數**

- 語法 `{{name}}`，名稱規則 `^[a-zA-Z][a-zA-Z0-9_]{0,31}$`，不支援運算式。
- 來源與優先序：系統變數 > 事件變數 > 任務參數 > 用戶資料。

| 來源 | 變數 |
|---|---|
| 系統 | `trackingLink`（`link` 加上 `mkt_msg={messageId}`）、`messageId` |
| 用戶資料 | `nickname` |
| 事件 | `COUPON_EXPIRING`：`couponName`、`expireAt`；`CART_ABANDONED`：`skuId` |
| 任務參數 | 任意，於任務 `params` 提供（例：`campaignName`） |

### 3.2 管理端：觸達任務

| 方法 | 路徑 | 角色 | 說明 | PRD |
|---|---|---|---|---|
| POST | `/api/v1/admin/reach-tasks` | OPERATOR | 建立（`taskType` = `SCHEDULED`／`EVENT`），狀態 DRAFT | RCH-004、015 |
| PUT | `/api/v1/admin/reach-tasks/{id}` | OPERATOR | 修改草稿 | RCH-004 |
| GET | `/api/v1/admin/reach-tasks/{id}` | OPERATOR | | |
| GET | `/api/v1/admin/reach-tasks` | OPERATOR | `taskType`、`status`、`channel`、分頁 | |
| DELETE | `/api/v1/admin/reach-tasks/{id}` | OPERATOR | 只限 DRAFT | |
| POST | `/api/v1/admin/reach-tasks/{id}/schedule` | OPERATOR | SCHEDULED：DRAFT → SCHEDULED（鎖定人群） | RCH-004 |
| POST | `/api/v1/admin/reach-tasks/{id}/activate` | OPERATOR | EVENT：DRAFT → ACTIVE（鎖定人群過濾版本） | RCH-015 |
| POST | `/api/v1/admin/reach-tasks/{id}/pause` | OPERATOR | RUNNING／ACTIVE → PAUSED | RCH-013 |
| POST | `/api/v1/admin/reach-tasks/{id}/resume` | OPERATOR | PAUSED → RUNNING／ACTIVE | RCH-013 |
| POST | `/api/v1/admin/reach-tasks/{id}/cancel` | OPERATOR | SCHEDULED／RUNNING／PAUSED → CANCELLED | RCH-013 |
| POST | `/api/v1/admin/reach-tasks/{id}/end` | OPERATOR | EVENT → ENDED | 6.10 |
| GET | `/api/v1/admin/reach-tasks/{id}/executions` | OPERATOR | 批次與分片進度 | RCH-005 |
| GET | `/api/v1/admin/reach-tasks/{id}/report` | OPERATOR | 成效報表 | RCH-011 |
| GET | `/api/v1/admin/reach-tasks/{id}/messages` | OPERATOR | 訊息明細：`status`、`skipReason`、`userId`、`channel`、`from`／`to`，游標分頁（個資遮罩）；查 ES `mkt_reach_record`，ES 不可用時改查 MySQL（只支援 `status`、`skipReason`、`userId`） | RCH-011、RCH-027 |
| GET | `/api/v1/admin/reach-records` | OPERATOR | 跨任務的觸達明細：`taskId`、`userId`、`channel`、`status`、`skipReason`、`from`／`to`（建立時間），`size` ≤ 100，`cursor` 為上一頁最後一筆的排序值；查 ES | RCH-027 |
| GET | `/api/v1/admin/reach-records/summary` | OPERATOR | 成效彙總（M5）：`taskId`、`channel`、`from`／`to`（業務日）、`groupBy` = `CHANNEL`／`DAY`；每組 `{key, messages, sent, delivered, opened, clicked, converted, conversionAmount, rates{deliveryRate, openRate, ctr, conversionRate}}`；ES aggregation，ES 不可用時改用 MySQL 彙總（此時必須指定 `taskId`，否則 30040） | RCH-028 |

**建立定時任務 request**

```json
{
  "name": "雙 11 開搶通知",
  "taskType": "SCHEDULED",
  "channel": "APP_PUSH",
  "templateId": "1857…",
  "params": { "campaignName": "雙 11 新客 100 元券", "link": "app://campaign/1855…" },
  "audienceId": "1855…",
  "scheduleAt": "2026-11-11T10:00:00+08:00",
  "sendNow": false,
  "quietPolicy": "DEFER",
  "messageTtlMinutes": 1440,
  "conversionGoal": { "type": "CAMPAIGN_PARTICIPATION", "campaignId": "1855…" }
}
```

**建立事件任務 request（差異欄位）**

```json
{
  "taskType": "EVENT",
  "trigger": { "type": "CART_ABANDONED", "delayMinutes": 30 },
  "cooldownHours": 24,
  "activeFrom": "2026-11-01T00:00:00+08:00",
  "activeTo": "2026-11-30T23:59:59+08:00",
  "audienceId": null
}
```

`trigger` 也可以是 `{ "type": "COUPON_EXPIRING", "campaignId": "1855…" }`（`campaignId` 選填）或 `{ "type": "USER_REGISTERED" }`（P1）。

**任務報表 response `data`**

```json
{
  "taskId": "1858…",
  "targetCount": 100000,
  "dispatched": 100000,
  "pending": 0,
  "deferred": 1200,
  "sent": 95000,
  "delivered": 93100,
  "failed": 1900,
  "opened": 20000,
  "clicked": 8000,
  "skipped": { "FREQ_CAPPED": 2500, "QUIET_HOURS": 0, "DUPLICATE": 0, "UNSUBSCRIBED": 300, "NO_CONTACT": 0, "EXPIRED": 0, "MISSING_VARIABLE": 0, "AUDIENCE_MISMATCH": 0 },
  "conversions": 650,
  "conversionAmount": 325000.00,
  "rates": { "deliveryRate": 0.98, "openRate": 0.2148, "ctr": 0.0859, "conversionRate": 0.0070, "freqCapRate": 0.025 },
  "asOf": "2026-11-11T10:06:00+08:00"
}
```

- `sent`、`delivered`、`opened` 依 PRD 8.1「達到該狀態以上」累計（例：CLICKED 也算 delivered）。
- 報表以 `reach_message` 依 `(task_id, status)` 彙總，結果快取 30 秒（PRD：報表延遲 ≤ 1 分鐘）。

### 3.3 管理端：設定與稽核

| 方法 | 路徑 | 角色 | 說明 | PRD |
|---|---|---|---|---|
| GET / PUT | `/api/v1/admin/reach-settings/frequency-cap` | ADMIN | `{global, channels: {APP_PUSH, SMS, EMAIL, IN_APP}}`；global 涵蓋外部通道，IN_APP 自成上限；通道上限不得超過 global（30030） | RCH-017 |
| GET / PUT | `/api/v1/admin/reach-settings/quiet-hours` | ADMIN | `{start, end, channels, deferJitterMinutes}` | RCH-018 |
| GET / PUT | `/api/v1/admin/reach-settings/channel-rate-limit` | ADMIN | 每通道 QPS | RCH-008 |
| GET | `/api/v1/admin/frequency/users/{userId}` | ADMIN | 頻控稽核：`date`（預設今天）→ 各通道已計數與上限 | 1.3 |

### 3.4 用戶端

| 方法 | 路徑 | 說明 | PRD |
|---|---|---|---|
| GET | `/api/v1/app/inbox` | 站內信列表，游標分頁 | RCH-014 |
| POST | `/api/v1/app/inbox/{messageId}/read` | 標記已讀（＝開啟） | RCH-014 |
| POST | `/api/v1/app/reach/messages/{messageId}/open` | 回報開啟（推播被點開時由 App 呼叫） | RCH-010 |
| POST | `/api/v1/app/reach/messages/{messageId}/click` | 回報點擊 | RCH-010 |
| GET | `/api/v1/app/reach/subscriptions` | 我的各通道訂閱狀態 | RCH-020 |
| PUT | `/api/v1/app/reach/subscriptions/{channel}` | `{subscribed: false}` | RCH-020 |

開啟／點擊 API 會驗證 `messageId` 屬於 `X-User-Id`，不屬於時回傳 `30020`（不洩漏訊息是否存在）；成功時在回應前直接套用（與回執消費端相同的條件更新，同一交易寫 outbox），讓用戶點擊後立即參與或下單也能被歸因；通道商的回執仍經 `MKT_REACH_RECEIPT`。（M8 修正：原本只送出 MQ 回執，點擊後立即參與時轉換消費端常比點擊回執先處理，導致無法歸因。）

---

## 4. 通用管理 API（各服務都提供，由 common 實作）

| 方法 | 路徑（經 Gateway） | 角色 | 說明 | PRD |
|---|---|---|---|---|
| GET | `/api/v1/admin/dlq/{service}/messages` | ADMIN | 查詢：`consumerGroup`、`status`、`from`、`to`、分頁 | RCH-012 |
| GET | `/api/v1/admin/dlq/{service}/messages/{id}` | ADMIN | 詳情（含 payload） | RCH-012 |
| POST | `/api/v1/admin/dlq/{service}/messages/{id}/resend` | ADMIN | 以原 topic／tag／keys 重新送出，狀態改 RESENT | RCH-012 |
| POST | `/api/v1/admin/dlq/{service}/messages/{id}/ignore` | ADMIN | 標記忽略 | RCH-012 |
| POST | `/api/v1/admin/dlq/{service}/outbox/{id}/resend` | ADMIN | 重送 FAILED 的 outbox 記錄 | ADR-0001 |
| GET | `/api/v1/admin/audit-logs/{service}` | ADMIN | `resourceType`、`resourceId`、`actorId`、分頁 | CMP-009 |

`{service}` ∈ `campaign`、`audience`、`reach`。

**Elasticsearch 管理（只有使用 ES 的服務：`audience`、`reach`；PLT-013、AUD-016、RCH-029）**

| 方法 | 路徑（經 Gateway） | 角色 | 說明 |
|---|---|---|---|
| GET | `/api/v1/admin/es/{service}/indices` | ADMIN | 各別名的實體 index、mapping 版本、文件數、是否重建中 |
| POST | `/api/v1/admin/es/{service}/indices/{alias}/rebuild` | ADMIN | 從 MySQL 全量重建；回傳任務 `{id, status}`；已有重建進行中時 `90013` |
| GET | `/api/v1/admin/es/{service}/rebuild-jobs/{id}` | ADMIN | `{indexAlias, targetIndex, status, processed, errorMessage, startedAt, finishedAt}` |

`{alias}` 不是該服務的 index 時回 `90012`。

---

## 5. mock-service

| 方法 | 路徑 | 說明 | PRD |
|---|---|---|---|
| POST | `/mock/v1/tokens/admin` | `{adminId, role, ttlMinutes?}` → admin JWT（只在 local profile 啟用） | PLT-006 |
| POST | `/mock/v1/tokens/app` | `{userId, deviceId?, ttlMinutes?}` → app JWT | PLT-006 |
| POST | `/mock/v1/users/generate` | `{count, seed?}`，非同步產生用戶並送出 `USER_REGISTERED`；可指定等級、城市、註冊時間分佈 | PLT-011 |
| GET | `/mock/v1/users/{userId}` | | PLT-011 |
| PATCH | `/mock/v1/users/{userId}` | 修改屬性並送出 `USER_PROFILE_UPDATED` | PLT-011 |
| POST | `/mock/v1/events` | 送出行為事件：`{userId, type: PAGE_VIEW／CART_ADD／LOGIN, attributes, occurredAt?}`；`occurredAt` 可指定過去時間，方便建立行為資料 | PLT-011 |
| POST | `/mock/v1/events/batch` | 批次產生事件（壓測與 demo 資料） | PLT-011 |
| POST | `/mock/v1/orders` | 付款下單：`{userId, amount, couponIds[]}` → 送出 `ORDER_PAID` | PLT-011 |
| GET / PUT | `/mock/v1/channels/{channel}/config` | `{latencyMs, failureRate, deliveryFailureRate, qpsLimit, receiptMaxDelayMs}`；`channel` ∈ `APP_PUSH`、`SMS`、`EMAIL` | RCH-007 |
| GET | `/mock/v1/channels/{channel}/records` | 通道收到的訊息，新的在前（`messageId` 篩選；收件者遮罩） | RCH-007 |
| POST | `/internal/v1/channels/{channel}/send` | reach 呼叫的通道 API（見下） | RCH-007 |
| POST | `/internal/v1/users/contacts` | `{userIds[≤500]}` → `[{userId, nickname, phone, email, pushToken, marketingConsentSms, marketingConsentEmail}]` | — |
| GET | `/internal/v1/users` | audience 全量同步：游標分頁 | AUD-002 |

**通道發送 API**

```json
// request
{ "messageId": "1859…", "recipient": "0912345678", "title": "…", "content": "…", "link": "…" }
// 200：已受理 → data { "providerMsgId": "p-…" }，0–5 秒後送出 MKT_REACH_RECEIPT
// 400：不可重試（號碼無效、內容超長）
// 429：超過模擬 QPS（可重試）
// 500／503：模擬失敗（可重試，依 failureRate）
```

---

## 6. 錯誤碼

### 6.1 分段與 HTTP 對照

| 範圍 | 服務 |
|---|---|
| `0` | 成功 |
| `1xxxx` | campaign（10xxx 活動管理、11xxx 參與、12xxx 券、13xxx 黑名單與設定） |
| `2xxxx` | audience |
| `3xxxx` | reach |
| `9xxxx` | 平台共通（含 Gateway） |

| 類別 | HTTP |
|---|---|
| 參數或格式錯誤 | 400 |
| 未登入／token 無效 | 401 |
| 權限不足、不符參與資格、黑名單 | 403 |
| 資源不存在 | 404 |
| 狀態衝突、業務規則拒絕（已搶完、超過限額）、樂觀鎖衝突 | 409 |
| 限流 | 429 |
| 依賴服務不可用 | 503 |
| 未預期錯誤 | 500 |

### 6.2 錯誤碼表

**共通 9xxxx**

| 代碼 | 名稱 | HTTP | 說明 |
|---|---|---|---|
| 90000 | `BAD_REQUEST` | 400 | 參數驗證失敗 |
| 90001 | `UNAUTHORIZED` | 401 | |
| 90002 | `FORBIDDEN` | 403 | 角色不足 |
| 90003 | `NOT_FOUND` | 404 | 路徑不存在 |
| 90004 | `METHOD_NOT_ALLOWED` | 405 | |
| 90005 | `TOO_MANY_REQUESTS` | 429 | Gateway 限流 |
| 90006 | `VERSION_CONFLICT` | 409 | 樂觀鎖衝突，請重新讀取 |
| 90007 | `DEPENDENCY_UNAVAILABLE` | 503 | |
| 90008 | `IDEMPOTENCY_KEY_INVALID` | 400 | 格式錯誤 |
| 90009 | `IDEMPOTENT_REQUEST_PROCESSING` | 409 | 管理端同 key 請求處理中 |
| 90010 | `DLQ_MESSAGE_NOT_FOUND` | 404 | |
| 90011 | `DLQ_MESSAGE_ALREADY_HANDLED` | 409 | |
| 90012 | `ES_INDEX_NOT_FOUND` | 404 | 別名不屬於該服務 |
| 90013 | `ES_REBUILD_RUNNING` | 409 | 同一個 index 已有重建進行中 |
| 90014 | `ES_REBUILD_JOB_NOT_FOUND` | 404 | |
| 99999 | `INTERNAL_ERROR` | 500 | |

**campaign 1xxxx**

| 代碼 | 名稱 | HTTP | 說明 |
|---|---|---|---|
| 10001 | `CAMPAIGN_NOT_FOUND` | 404 | |
| 10002 | `CAMPAIGN_STATUS_INVALID` | 409 | 目前狀態不允許此操作 |
| 10003 | `CAMPAIGN_NOT_EDITABLE` | 409 | |
| 10004 | `CAMPAIGN_VALIDATION_FAILED` | 400 | 提交驗證失敗，`data` 為違規清單 |
| 10005 | `SELF_REVIEW_FORBIDDEN` | 403 | 不能審核自己建立的活動 |
| 10006 | `CAMPAIGN_ALREADY_EXPIRED` | 409 | 核准時已超過結束時間 |
| 10007 | `STOCK_DECREASE_NOT_ALLOWED` | 400 | |
| 10008 | `END_TIME_SHORTEN_NOT_ALLOWED` | 400 | |
| 10009 | `PREHEAT_FAILED` | 500 | |
| 10010 | `AUDIENCE_REFERENCE_FAILED` | 503 | 提交時鎖定人群失敗 |
| 11001 | `CAMPAIGN_NOT_ACTIVE` | 409 | 未開始、已結束、已下線或預熱未完成 |
| 11002 | `PARTICIPANT_BLOCKED` | 403 | 黑名單（不揭露命中類型） |
| 11003 | `PARTICIPATION_RATE_LIMITED` | 429 | 用戶級限流 |
| 11004 | `MEMBER_LEVEL_NOT_MET` | 403 | |
| 11005 | `NEW_CUSTOMER_ONLY` | 403 | |
| 11006 | `AUDIENCE_NOT_MATCHED` | 403 | |
| 11007 | `MUTEX_CAMPAIGN_JOINED` | 409 | 已參與同互斥群組的活動 |
| 11008 | `TOTAL_LIMIT_EXCEEDED` | 409 | |
| 11009 | `DAILY_LIMIT_EXCEEDED` | 409 | |
| 11010 | `SOLD_OUT` | 409 | |
| 11011 | `BUDGET_EXHAUSTED` | 409 | |
| 11012 | `IDEMPOTENCY_KEY_REQUIRED` | 400 | |
| 11013 | `PARTICIPATION_PROCESSING` | 409 | 同 key 請求處理中 |
| 11014 | `ELIGIBILITY_UNAVAILABLE` | 503 | 門檻判斷服務不可用（系統忙碌，請稍後再試） |
| 11015 | `PARTICIPATION_SYSTEM_BUSY` | 503 | MQ／Redis 異常 |
| 12001 | `COUPON_NOT_FOUND` | 404 | |
| 13001 | `BLACKLIST_NOT_FOUND` | 404 | |
| 13002 | `SETTING_INVALID` | 400 | |

**audience 2xxxx**

| 代碼 | 名稱 | HTTP | 說明 |
|---|---|---|---|
| 20001 | `TAG_NOT_FOUND` | 404 | |
| 20002 | `TAG_CODE_DUPLICATED` | 409 | |
| 20003 | `RULE_TREE_INVALID` | 400 | `data` 為節點錯誤清單 |
| 20004 | `BUILTIN_TAG_IMMUTABLE` | 409 | |
| 20005 | `TAG_VALUE_INVALID` | 400 | 自訂標籤值型別不符 |
| 20010 | `AUDIENCE_NOT_FOUND` | 404 | |
| 20011 | `AUDIENCE_DISABLED` | 409 | 停用的人群不能被新的引用選擇 |
| 20012 | `AUDIENCE_REFERENCED` | 409 | 被引用中不可刪除 |
| 20013 | `AUDIENCE_VERSION_NOT_FOUND` | 404 | |
| 20014 | `AUDIENCE_TYPE_MISMATCH` | 409 | 例：對 DYNAMIC 人群手動產生快照 |
| 20020 | `SNAPSHOT_NOT_FOUND` | 404 | |
| 20021 | `SNAPSHOT_NOT_READY` | 409 | 沒有 COMPLETED 快照 |
| 20022 | `SNAPSHOT_SIZE_EXCEEDED` | 409 | 超過上限 |
| 20030 | `IMPORT_FILE_INVALID` | 400 | |
| 20031 | `BATCH_SIZE_EXCEEDED` | 400 | |
| 20040 | `SYNC_JOB_RUNNING` | 409 | 已有同步任務執行中 |

**reach 3xxxx**

| 代碼 | 名稱 | HTTP | 說明 |
|---|---|---|---|
| 30001 | `TEMPLATE_NOT_FOUND` | 404 | |
| 30002 | `TEMPLATE_VARIABLE_INVALID` | 400 | 變數語法或名稱不合法 |
| 30003 | `TEMPLATE_CONTENT_TOO_LONG` | 400 | 超過通道字數限制（PRD 6.18） |
| 30004 | `TEMPLATE_IN_USE` | 409 | |
| 30005 | `TEMPLATE_INVALID` | 400 | 必填欄位缺漏、通道沒有的欄位（例：SMS 帶標題）、模板已停用 |
| 30010 | `TASK_NOT_FOUND` | 404 | |
| 30011 | `TASK_STATUS_INVALID` | 409 | |
| 30012 | `SCHEDULE_TIME_INVALID` | 400 | 排程時間 < 現在＋1 分鐘 |
| 30013 | `TASK_CONFIG_INVALID` | 400 | 例：事件任務缺少 trigger、延遲分鐘超出範圍 |
| 30014 | `CHANNEL_TEMPLATE_MISMATCH` | 400 | 模板通道與任務通道不同 |
| 30015 | `GOAL_CAMPAIGN_INVALID` | 400 | 轉換目標活動不存在 |
| 30016 | `AUDIENCE_INVALID` | 400 | audience-service 拒絕鎖定（人群不存在、停用、沒有完成的快照） |
| 30020 | `MESSAGE_NOT_FOUND` | 404 | |
| 30030 | `SETTING_INVALID` | 400 | 例：通道上限 > 全域上限 |
| 30040 | `DEPENDENCY_UNAVAILABLE` | 503 | audience／campaign 無法連線，可重試；不帶 `taskId` 的明細查詢在 ES 不可用時 |
