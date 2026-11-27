# ADR-0006：JWT 簽發與驗證使用 Spring Security OAuth2 JOSE（Nimbus）

- 狀態：已接受（2026-11-27）
- 日期：2026-11-27

## 背景

PRD PLT-004 要求 Gateway 以 JWT 驗證管理端與用戶端（不同金鑰與 issuer）；PLT-006 要求 mock-service 簽發開發用 token。CLAUDE.md 第 3 節的技術棧沒有列出 JWT 函式庫，引入前需要 ADR 並詢問。

## 選項

| 選項 | 說明 |
|---|---|
| A. `spring-boot-starter-oauth2-resource-server`（Gateway，WebFlux）＋`spring-security-oauth2-jose`（mock-service） | Spring 官方元件，版本由 Spring Boot BOM 管理；底層為 Nimbus JOSE＋JWT；支援 `ReactiveJwtDecoder`、`NimbusJwtEncoder` |
| B. JJWT（`io.jsonwebtoken`） | 輕量，但不是 Spring 生態，需自行處理版本與 WebFlux 整合 |
| C. 自行實作 HS256 簽章與驗證 | 不建議，容易出現安全漏洞 |

## 決定

採用 **A**：

- Gateway：兩個 `NimbusReactiveJwtDecoder`（admin、app 各自的 HS256 金鑰），依路徑前綴選用，並驗證 `iss`、`exp`；不使用 Spring Security 的 session 或登入功能，只用 JWT 驗證能力。
- mock-service：`NimbusJwtEncoder` 簽發 token，只在 `local` profile 啟用該 controller。
- 下游業務服務**不**引入 Spring Security，只讀取 Gateway 注入的 header（`X-Admin-Role` 等），角色檢查由 common 的 interceptor 處理。

## 後果

- 新增依賴：`spring-boot-starter-oauth2-resource-server`（gateway）、`spring-security-oauth2-jose`（mock-service），版本跟隨 Spring Boot 3.2.x BOM，無需額外版本管理。
- 金鑰透過環境變數（K8s Secret）注入，長度 ≥ 256 bits。

## 實作補充（M6，2026-11-28）

- Gateway 改為只引入 `spring-security-oauth2-jose`（`NimbusReactiveJwtDecoder` 所在的模組），不引入 `spring-boot-starter-oauth2-resource-server`：resource server starter 會連帶啟用 Spring Security 的 WebFlux filter chain，而本專案只需要驗證 token。驗證邏輯一樣是 Nimbus，與原決定的差異只在少了不會用到的 filter chain；另外排除 `ReactiveUserDetailsServiceAutoConfiguration`，避免建立預設帳號。
- 驗證內容：HS256 簽章、`iss`、`exp`／`nbf`；admin token 需要 `sub` 與合法的 `role`，app token 的 `sub` 必須是正整數的用戶 ID。admin 與 app 使用不同金鑰，用錯類型的 token 會因簽章不符被拒（401、`90001`）。
- mock-service 的 token API 以 `mkt.mock.tokens.enabled` 控制，只有 local profile 設為 `true`；金鑰與 Gateway 相同（`MKT_JWT_ADMIN_SECRET`、`MKT_JWT_APP_SECRET`）。
