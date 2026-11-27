# ADR-0005：死信佇列以「應用層 DLQ 表」實作查詢與重送

- 狀態：已接受（2026-11-27）
- 日期：2026-11-27

## 背景

CLAUDE.md 6.3 與 PRD RCH-012 要求：消費失敗超過重試次數進入死信佇列，並提供查詢與重送。RocketMQ 原生會把超過重試次數的訊息移到 `%DLQ%<ConsumerGroup>` topic。

## 選項

| 選項 | 優點 | 缺點 |
|---|---|---|
| A. 使用原生 `%DLQ%` topic，管理 API 透過 admin 工具查詢 | 不需額外的表 | DLQ topic 預設權限只可寫、不可讀，需額外修改權限；依時間、group、錯誤原因查詢不方便；需引入 `rocketmq-tools` 等管理端依賴；沒有失敗原因 |
| B. 應用層 DLQ：最後一次重試仍失敗時，由消費端把訊息寫入服務自己的 `mq_dead_letter` 表並 ACK | 可依 group、時間、狀態查詢；記錄失敗原因；重送與狀態追蹤簡單；容易測試 | 寫入 DLQ 表本身可能失敗（此時不 ACK，交回 RocketMQ 重試，最後仍會進原生 DLQ） |

## 決定

採用 **B. 應用層 DLQ**，由 `marketing-common` 的消費基底類別實作：

1. 消費失敗且 `reconsumeTimes < maxReconsumeTimes - 1`：丟出例外，交給 RocketMQ 重試。
2. 最後一次仍失敗，或判斷為「不可重試」的錯誤（例：反序列化失敗）：寫入 `mq_dead_letter`（topic、tag、keys、payload、失敗原因、重試次數），成功後 ACK，並增加 `mkt_dlq_messages_total` 指標。
3. 管理 API：查詢、查看詳情、重送（以原 topic、tag、keys 重新送出，狀態改 `RESENT`）、忽略。
4. 原生 `%DLQ%` 只作為最後防線（DLQ 表寫入失敗時）；運維文件說明如何用 `mqadmin` 查看。

## 後果

- 重送的訊息會被**所有**訂閱該 topic 的 consumer group 收到（RocketMQ 沒有「只送給某個 group」的能力）。因此所有消費端都必須冪等，這也是本系統原本的要求。
- 每個服務的 schema 都有 `mq_dead_letter`。
