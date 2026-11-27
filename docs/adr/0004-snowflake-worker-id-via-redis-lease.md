# ADR-0004：Snowflake worker ID 以 Redis 租約分配

- 狀態：已接受（2026-11-27）
- 日期：2026-11-27

## 背景

CLAUDE.md 規定主鍵為 Snowflake BIGINT。Snowflake 需要每個執行個體有不重複的 worker ID（10 bits，0–1023）。在 K8s 上 Pod 會動態增減（HPA），Deployment 的 Pod 名稱沒有固定序號。

## 選項

| 選項 | 問題 |
|---|---|
| A. 設定檔或環境變數指定 | HPA 擴容時無法保證不重複 |
| B. StatefulSet 序號 | 服務本身是無狀態的，改用 StatefulSet 只為了 ID 不划算 |
| C. 由 IP 或 Pod 名稱雜湊 | 有碰撞機率 |
| D. 啟動時向 Redis 取得租約 | 需要依賴 Redis（本來就依賴），需續約 |
| E. 使用 DB 表分配 | 每個服務各自一張表，與 D 類似但較重 |

## 決定

採用 **D. Redis 租約**，由 `marketing-common` 提供：

1. 啟動時從隨機起點依序嘗試 `SET mkt:common:worker:{service}:{id} <podName> NX EX 60`，取得第一個成功的 ID。
2. 每 20 秒續約（只在值仍為自己時才延長，以 Lua 比對）；續約連續失敗超過 40 秒，停止產生 ID（拋出例外）並讓 readiness 變為 DOWN，避免與新取得同一 ID 的 Pod 衝突。
3. 時間位元 41 bits（毫秒），epoch `2026-01-01T00:00:00Z`，可用約 69 年；序號 12 bits（每毫秒 4,096 個）。
4. 時鐘回撥 ≤ 5ms 時等待，> 5ms 時拋出例外。
5. 同一個服務共用 1,024 個 worker ID；不同服務之間 ID 可能重複，但各自在不同的表中，不影響。

## 後果

- 服務啟動依賴 Redis；Redis 不可用時無法啟動（本來參與等核心功能就依賴 Redis）。
- 租約在 `SmartLifecycle.start()`（所有 singleton 建立完成後、Web server 與 MQ consumer 啟動前）取得，關機時最後釋放。**不在 bean 建立期間連線 Redis**：M0 實測發現 Lettuce 的指令延遲指標會在 netty 執行緒上延遲查找 tracing bean，若主執行緒正持有 singleton 鎖建立 bean 並等待 Redis 回應，兩者會死結。因此 bean 的初始化回呼中不得產生 ID。
- 沒有 Redis 的服務（mock-service，單一副本）以 `mkt.id.worker-id` 指定固定值；gateway 以 `mkt.id.enabled=false` 關閉。
- 測試時可用固定 worker ID 的實作替換。
