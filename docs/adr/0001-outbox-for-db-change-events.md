# ADR-0001：DB 變更與事件送出採用 Outbox 表

- 狀態：已接受（2026-11-27）
- 日期：2026-11-27

## 背景

許多流程需要「DB 有變更就一定送出事件」（PRD 7.3）：活動狀態變更 → `MKT_CAMPAIGN_STATUS_CHANGED`、參與落庫 → `MKT_REWARD_GRANT`、券到期掃描 → `MKT_COUPON_EXPIRING`、核銷 → `MKT_COUPON_REDEEMED`、觸達分片建立 → `MKT_REACH_DISPATCH`。CLAUDE.md 規定交易內不得發送非交易 MQ 訊息，必須選擇交易訊息或 Outbox。

## 選項

| 選項 | 優點 | 缺點 |
|---|---|---|
| A. RocketMQ 交易訊息（本地交易＝DB 交易） | 不需要額外的表；broker 回查 | 每種事件都要寫回查邏輯（查 DB 判斷交易是否提交）；一個交易內產生多則訊息（例：一次建立多個分片）不好處理；整合測試需要真的 broker 回查流程，較難測 |
| B. Outbox 表＋relay | 與業務資料同一個 DB 交易，正確性直觀；一個交易可寫多則；可查詢、可重送；容易用 Testcontainers 測 | 多一張表與一個 relay；有額外延遲（以提交後立即送出降低） |
| C. 交易提交後直接送（best effort） | 最簡單 | 提交後、送出前當機就遺失事件，不符合需求 |

## 決定

採用 **B. Outbox**，作為 DB 變更事件的統一做法：

1. 業務交易內寫入 `outbox_message`。
2. 交易提交後由非同步執行緒立即送出（一般情況延遲 < 50ms）。
3. 排程每秒掃描補送，以條件更新取得租約，送出時不持有 DB 交易。
4. 送出超過 10 次仍失敗 → `FAILED`，告警，可透過管理 API 重送。

Outbox 寫入、relay、清除排程由 `marketing-common` 提供（MyBatis mapper 與 auto-configuration），各服務只要在 Flyway 建表。

**例外**：參與流程的「本地交易」是 Redis Lua，不是 DB 交易，Outbox 不適用，改用交易訊息（ADR-0002）。

## 後果

- 事件為「至少一次」投遞，所有消費端都必須冪等（見 `docs/design/04-mq.md` 第 5 節）。
- 每個服務的 schema 都有 `outbox_message`；已送出的記錄保留 3 天後刪除。
- 事件順序不保證，消費端不得依賴順序。
