# ADR-0002：參與流程以 RocketMQ 交易訊息串接 Redis 扣減

- 狀態：已接受（2026-11-27）
- 日期：2026-11-27

## 背景

參與流程在 Redis 以 Lua 原子扣減（庫存、預算、限額），成功後要送 `MKT_CAMPAIGN_PARTICIPATED` 讓消費端非同步落庫與發獎。PRD 6.2 要求「Redis 已扣減的都會落庫」，且不得超賣。難點在於 Redis 與 MQ 之間沒有共同的交易。

## 選項

| 選項 | 說明 | 問題 |
|---|---|---|
| A. 先 Lua 扣減，再同步送 MQ；失敗時回補 Redis | 最直覺 | 送出逾時但其實已送達時，回補 Redis 會讓庫存被別人再扣一次，而原本那則訊息仍會落庫 → **超賣** |
| B. 先 Lua 扣減並寫流水，不送 MQ；由排程掃描流水落庫 | 不依賴 MQ | 落庫延遲取決於掃描頻率，難以達成「發獎 P99 ≤ 5 秒」；排程成為瓶頸 |
| C. 交易訊息：half message → 本地交易 = Lua 扣減 → COMMIT／ROLLBACK；broker 回查流水 | Redis 扣減與訊息投遞一致：扣減成功 ⇔ 訊息可見 | 每個通過預檢的請求多一次 half message 往返（約數毫秒）；需要可查的扣減流水 |
| D. 同步寫 DB 參與記錄 | 強一致 | DB 成為搶券熱點，違背 CLAUDE.md 6.1 的設計原則 |

## 決定

採用 **C. 交易訊息**：

1. Java 端先做低成本預檢（冪等、狀態時間、黑名單、限流、門檻、庫存 > 0、用戶次數），擋掉大部分無效請求，不產生 half message。
2. 送出 half message（`PID_CAMPAIGN_PARTICIPATION_TX`），在 `executeLocalTransaction` 執行 `participate.lua`。
3. Lua 成功 → COMMIT；拒絕 → ROLLBACK；例外 → UNKNOWN（交給回查）。
4. Lua 成功時同時寫入扣減流水（`journal` HASH＋`journal-idx` ZSET），作為回查依據。
5. `checkLocalTransaction`：流水存在 → COMMIT；不存在且訊息已超過 10 秒 → ROLLBACK；否則 UNKNOWN。
6. 落庫消費端寫入 DB 後刪除流水；對帳任務處理超過 2 分鐘仍未落庫的流水（補寫或回補）。

## 後果

- 正常路徑沒有「回補 Redis」的動作，因此不會因為 MQ 逾時而超賣。
- 極端情況：本地交易執行得太晚（例：長時間 GC），broker 已經 ROLLBACK，但 Lua 仍扣減成功 → 流水沒有對應的 DB 記錄 → 對帳在 2–7 分鐘內補寫參與記錄並發獎。用戶看到的是成功，券會晚幾分鐘到。
- `MKT_CAMPAIGN_PARTICIPATED` topic 必須建立為 TRANSACTION 類型；整合測試需要真實的 RocketMQ（Testcontainers）。
- 已搶完之後的大量請求由「庫存 > 0」預檢擋下，不會打到 broker。

## 實作補充（M2，2026-11-27）

- **訊息內容是「參與請求」，最終結果在流水**：half message 在 Lua 執行前送出，內容之後無法修改，但 `seq`（第幾次參與）以及抽獎「抽中但庫存或預算不足 → 未中獎」的結果都要等 Lua 才知道。因此訊息 body 只帶請求（participationId、活動、用戶、抽出的候選獎品、業務日、冪等鍵、IP、裝置），tag 為玩法；最終結果（`seq`、實際獎品、成本）由 Lua 與扣減原子地寫入流水，落庫消費端以流水為準。流水同時是回查依據，所以「訊息可見 ⇔ 流水存在」。流水格式：`userId|prizeId|seq|costCents|bizDate|ts|idemKey|playType`。
- **其他服務**（audience 行為聚合、reach 轉換歸因）只需要「誰在何時參與了哪個活動」，直接使用訊息內容；committed 的訊息一定是成功參與（WIN 或 MISS）。
- **本地交易結果不明**（例：Lua 呼叫逾時）：先查流水，有則視為成功並回傳；沒有則回傳「系統忙碌」並釋放冪等鍵，broker 回查在 10 秒後 ROLLBACK。極少數情況下 Lua 其實晚一點才執行成功，用戶看到失敗但參與仍會落庫並發券。
- 冪等鍵處理中的狀態只保留 30 秒（避免服務當機後同一個 key 被卡住 24 小時），最終結果保留 24 小時。

