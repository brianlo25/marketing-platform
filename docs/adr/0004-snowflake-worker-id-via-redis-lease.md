# ADR-0004：Snowflake worker ID 以 Redis 租約分配

- 狀態：已被 [ADR-0012](0012-snowflake-worker-id-via-database-lease.md) 取代（2026-11-30）；原為已接受（2026-11-27）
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

## 實作補充（2026-11-30）：Redis 恢復後自動取回租約

**問題**：原本續約時只要 key 的值不是自己，一律當成「被別的實例取得」，永久停止產生 ID，而且不會再嘗試。Redis 斷線超過租約 TTL（60 秒）時，key 會在斷線期間過期；Redis 恢復後，每個實例續約時都看到 key 不存在，於是全部永久停用。`idGenerator` 只在 readiness 群組，K8s 不會重啟這些 Pod，整個系統要手動重啟才能恢復。

**修正**（`RedisLeaseWorkerIdProvider` 的 `RENEW` 腳本與 `renew()`）：續約腳本在 Redis 內原子地分辨三種情況：

| 回傳 | 情況 | 處理 |
|---|---|---|
| `RENEWED`（1） | key 是自己的 | 延長 TTL（原本的行為） |
| `RECLAIMED`（2） | key 不存在 | 同一個腳本內以 `SET NX PX` 取回同一個 worker ID，記錄 warn log；若原本已停用（超過 40 秒未續約），恢復產生 ID |
| `TAKEN`（0） | key 被別的實例持有 | 立即且永久停用（原本的行為） |

**為什麼安全**：判斷與取回在同一個 Lua 腳本內執行，別的實例若已經取得這個 ID，key 一定存在，結果會是 `TAKEN`，不會被搶走。取回前，本實例要嘛仍在有效期內（這段期間只有它在使用這個 ID），要嘛已超過 40 秒沒產生 ID；兩種情況下繼續使用同一個 ID 都不會與別人重疊。

key 在本實例仍有效時就消失（Redis 重啟時沒有持久化、主從切換時副本還沒收到、被誤刪），也會立即取回，以縮短別的實例取得同一個 ID 的機會。

**仍存在的限制**（未處理）：

- Redis 遺失 key 的那一刻，到本實例下一次續約（最多 20 秒）之間，若有新實例啟動並剛好取得同一個 ID，兩者會短暫同時使用，可能產生重複 ID；之後本實例續約得到 `TAKEN` 而停用。可行的改法是讓新取得租約的實例等待 `maxStaleness` 後才開始產生 ID，代價是每個實例啟動多 40 秒。
- `TAKEN` 時仍永久停用，需重新啟動才會取得新的 worker ID。正常情況下只會發生在上述資料遺失的情境。

測試：`RedisLeaseWorkerIdProviderIT` 的 `reclaimsTheLeaseWhenRedisLostTheKey`、`resumesAfterAnOutageLongerThanTheLease`、`neverTakesAKeyThatAnotherInstanceAcquiredMeanwhile`；前兩個在修正前的實作上會失敗。

