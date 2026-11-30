# ADR-0012：Snowflake worker ID 改以各服務資料庫的租約分配

- 狀態：已接受（2026-11-30）；取代 [ADR-0004](0004-snowflake-worker-id-via-redis-lease.md)
- 日期：2026-11-30

## 背景

ADR-0004 以 Redis 租約分配 Snowflake 的 worker ID（10 bits，0–1023），當時排除「DB 表分配」的理由是「每個服務各自一張表，與 Redis 類似但較重」。

2026-11-30 檢討「Redis 掛掉會不會產生重複 ID」時，確認 Redis 方案有兩個問題：

1. **租約可能憑空消失**：Redis 的持久化（AOF 每秒 fsync）與非同步主從複製，在重啟或主從切換時可能遺失最近的寫入，Redis 官方文件也明確表示不保證強一致。租約 key 消失時，原持有者在下一次續約前（最多 20 秒）仍以為自己持有，若此時有新實例取得同一個 ID，兩者會同時產生 ID，可能重複。
2. **多一個會導致無法產生 ID 的元件**：Redis 不可用 40 秒後，即使 MySQL 正常，需要新 ID 的寫入也全部失敗。

要在 Redis 上補第 1 點，必須讓新取得租約的實例等待 `maxStaleness`（40 秒）才開始產生 ID，這會讓大促時 HPA 擴容慢 40 秒。

需求優先順序：**不能產生重複 ID** 第一。

## 選項

| 選項 | 說明 |
|---|---|
| A. 維持 Redis 租約，加上「取得後等待 40 秒」 | 可關閉第 1 點；但每個實例啟動多 40 秒，Redis 仍是產生 ID 的必要條件 |
| B. 改用各服務自己 schema 的租約表 | 租約寫入是 InnoDB 交易，提交後即持久化；ID 本來就是要寫進同一個 MySQL，不多一個失敗點；不需要等待 |
| C. Kubernetes Lease 物件（`coordination.k8s.io`） | 機制與 A 相同但存在 API server；需要額外 RBAC，docker-compose 本機環境需要另一套做法 |

## 決定

採用 **B**。

1. **資料表**：campaign、audience、reach 各自的 schema 新增 `id_worker_lease`（Flyway `V5__create_id_worker_lease.sql`，三個服務內容相同）：`worker_id`（主鍵，0–1023）、`owner`、`expires_at`（UTC）、`created_at`、`updated_at`、`version`。worker ID 只需要在同一個服務內不重複，正好對應「每個服務獨立 schema」，也不會跨服務存取資料庫。
   - **主鍵例外**：CLAUDE.md 規定主鍵為 Snowflake BIGINT，但這張表是用來分配 Snowflake 需要的 worker ID，無法用 Snowflake 產生自己的主鍵；以 worker ID 本身作為主鍵。
2. **到期時間用資料庫時鐘**（`UTC_TIMESTAMP(3)`），與 Redis TTL 一樣不依賴各實例的時鐘。
3. **取得**：從隨機起點依序嘗試，每個 ID 先 `INSERT IGNORE`（沒人用過），失敗再以 `UPDATE … WHERE expires_at < UTC_TIMESTAMP(3)` 接手已過期的租約。兩者都是單列條件語句，同一個 ID 不可能有兩個實例同時成功。
4. **續約**（每 20 秒）：`UPDATE … WHERE owner = 我` 成功即延長；失敗時若整列不見（例如從舊備份還原），以 `INSERT IGNORE` 取回；被別的實例持有則立即停用，絕不搶回。已過期但沒被接手的租約仍屬於自己，直接延長即可：超過 40 秒未續約時本實例已停止產生 ID，恢復不會與別人重疊。
5. **時間參數不變**：TTL 60 秒、每 20 秒續約、超過 40 秒未續約即停止產生 ID 並讓 readiness DOWN。
6. **釋放**：關機時 `DELETE … WHERE owner = 我`。
7. **程式結構**：`LeaseWorkerIdProvider`（租約生命週期，與儲存無關）＋`WorkerLeaseStore` 介面＋`MyBatisWorkerLeaseStore`（SQL 在 `mapper/common/WorkerLeaseMapper.xml`）。Redis 實作與 `CommonRedisKeys` 移除。沒有 MyBatis 的服務仍可用 `mkt.id.worker-id` 指定固定值（mock-service）。
8. **prod 前提**：MySQL 須設定為提交即持久（`innodb_flush_log_at_trx_commit=1`、`sync_binlog=1`），主從切換不可遺失已提交的交易（半同步複製，或同步複寫的託管服務）。本機 docker-compose 與 K8s local overlay 為了速度設為每秒 fsync，只限本機。

## 後果

- Redis 不再是產生 ID 的必要條件；MySQL 不可用時寫入本來就會失敗，不增加新的失敗情境。
- 在 prod 前提成立時，「租約憑空消失」不再發生，新實例取得租約後可立即產生 ID，不需要等待。
- 每個實例每 20 秒一次單列 UPDATE，負載可忽略。
- **仍存在的限制**：租約安全依賴時間（停用 40 秒＜過期 60 秒）。若某個實例整個停頓超過 20 秒（例如極長的 GC），恢復後可能在發現租約已被接手前產生 ID。Snowflake ID 會寫入許多系統，無法做 fencing token 檢查，所以這點無法完全消除。大部分 ID 是資料表主鍵，重複時寫入會因主鍵衝突失敗，不會悄悄覆蓋。
- 被別的實例持有時（`TAKEN`）仍永久停用，需重新啟動才會取得新的 worker ID。
- 測試：`DatabaseLeaseWorkerIdProviderIT`（真實 MySQL、實際部署的 migration：取得、釋放、過期後才可接手、8 個實例同時搶同一個 ID 只有 1 個成功、被接手後停用、整列消失時取回、斷線超過租約後恢復）；各服務 `*ApplicationIT` 確認啟動後持有未過期的租約。
