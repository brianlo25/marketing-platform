# ADR-0010：容器映像、Kubernetes 部署結構與 log 格式

- 狀態：已接受（2026-11-28）
- 日期：2026-11-28

## 背景

CLAUDE.md 第 8 節把映像打包方式（Jib 或 Dockerfile）留到 M7 決定；第 3 節指定 Kubernetes＋Kustomize（base＋overlays）與 Spring Cloud Kubernetes（服務發現與 ConfigMap 設定）。設計文件 01 §7 也把 log 格式留到 M7。

## 選項

**映像**

| 選項 | 說明 |
|---|---|
| A. Jib Maven plugin | 不需要 Docker daemon；但要額外下載 plugin 與 base image，在本機 TLS 受攔截的環境（見 progress 已知問題）較難設定 |
| B. 一份共用的 Dockerfile（`ARG MODULE`） | 只依賴 Docker，與 docker-compose 相同的工具；映像內容一目了然 |

**服務發現與設定**

| 選項 | 說明 |
|---|---|
| A. 只用 Spring Cloud Kubernetes discovery | 依 CLAUDE.md；但本機 simple discovery 的 `localhost` 設定在叢集內會被合併進 Gateway 的實例清單（reactive composite discovery 會合併所有來源） |
| B. Spring Cloud Kubernetes discovery＋ConfigMap，並把 simple discovery 的位址改為 K8s Service DNS | 叢集內兩種來源給出的都是有效位址（Pod IP／Service DNS），不會路由到 `localhost` |

**log 格式**

| 選項 | 說明 |
|---|---|
| A. JSON（logstash-logback-encoder） | 需要新增依賴；Spring Boot 3.2 沒有內建結構化 log（3.4 才有） |
| B. 維持 Spring Boot 預設 pattern，MDC 帶 `traceId`／`spanId` 與服務名稱 | 不增加依賴；log 收集端以 pattern 解析 |

## 決定

1. **映像**：B。`deploy/docker/Dockerfile` 以 `eclipse-temurin:17-jre` 為基底，複製各模組的 Spring Boot fat jar，非 root 使用者（UID 10001），`-XX:MaxRAMPercentage=75 -Duser.timezone=UTC`。`scripts/build-images.sh` 建置全部映像（tag `marketing/<module>:local`）並可載入 kind／minikube。
2. **服務發現與設定**：B。各服務與 Gateway 引入 `spring-cloud-starter-kubernetes-client-all`，只在 `kubernetes` profile 啟用 discovery 與 `spring.config.import=optional:kubernetes:`（讀取與服務同名的 ConfigMap）；`MKT_*_URL` 在叢集內設為 Service DNS（例：`http://audience-service:8082`）。ServiceAccount＋Role 只授權讀取 services、endpoints、pods、configmaps。
3. **log**：B。不引入 JSON encoder；需要時可在之後升級 Spring Boot 3.4 使用內建結構化 log。
4. **Kustomize**：
   - `base`：namespace `marketing`、RBAC、共用 ConfigMap（連線位址）、5 個應用（gateway、campaign、audience、reach 的 Deployment＋Service＋HPA＋各自的 ConfigMap），probes 使用 `/actuator/health/readiness`、`/liveness`，`preStop` sleep 5 秒。
   - `overlays/local`：加上 mock-service 與單節點中介軟體（MySQL、Redis、RocketMQ namesrv＋broker＋建立 topic 的 Job、Elasticsearch），副本數 1，Gateway 以 NodePort 對外；Secret 由 `secretGenerator` 讀取 git 忽略的 `secrets.env`（範本 `secrets.env.example`）。
   - `overlays/prod`：假設中介軟體為外部託管服務，只提供連線設定；Gateway 以 Ingress 對外並信任 `X-Forwarded-For`；Secret 由部署流程事先建立（不放在 repo），ES 開啟安全機制（PRD Q15）。prod 不部署 mock-service，`MKT_MOCK_URL` 指向實際的會員／通道整合服務【假設】。

## 後果

- 新增依賴 `spring-cloud-starter-kubernetes-client-all`（版本由 Spring Cloud BOM 管理，屬第 3 節既定技術棧）。
- 不在 K8s 時 Spring Cloud Kubernetes 的自動設定不會啟用，測試與本機執行方式不變。
- 映像建置需要 Docker；CLAUDE.md 第 8 節的打包指令改為 `scripts/build-images.sh`。

## 實作補充（在 Docker Desktop K8s 實際部署後，2026-11-28）

- **startupProbe 上限 10 分鐘**（原 3 分鐘）：Web server 在 Flyway migration 之後才啟動，首次部署時多個服務同時啟動、節點 CPU 約 80%，audience 的 migration 被 probe 中途終止。MySQL DDL 不在交易內，留下「表已建、紀錄未寫」的狀態，之後每次重試都失敗。startupProbe 只影響啟動階段，liveness 不受影響。
- **local overlay 的資源**：單一節點承載全部中介軟體，應用程式 limit 640Mi（reach 1Gi，派發消費端較多）、JVM heap 取 limit 60%、限制 metaspace／code cache、SerialGC、Tomcat 50 條 thread；ES、RocketMQ heap 調降；HPA 在 local 上限 1（實測 HPA 自動擴充到 2 時把節點記憶體撐滿，API server 失去回應）。prod overlay 維持 base 設定與 2–6 的 HPA。
- **local 的 MySQL** 與 docker-compose 相同，使用 `innodb_flush_log_at_trx_commit=2`、`sync_binlog=0`（只限本機）。
- **topic 初始化**：`mqadmin` 失敗時 exit code 仍為 0，腳本改以輸出內容判斷成功並確認每個 topic 的路由（docker-compose 共用同一份腳本）。
