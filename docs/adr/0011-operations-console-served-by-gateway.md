# ADR-0011：簡易營運後台（由 Gateway 提供的靜態頁面）

- 狀態：已接受（2026-11-30）
- 日期：2026-11-30

## 背景

PRD v1.4 第 9 節把「前端管理後台與 App 畫面」列為範圍外，只提供 API 與 Swagger UI。M8 完成後，使用者要求加上一套簡易營運後台：用畫面走完 demo 情境（建立人群 → 建立活動 → 審核 → 觸達 → 用戶參與 → 查看成效），也能做日常操作。

限制條件：

- CLAUDE.md 第 3 節的技術棧沒有前端框架，也不能引入清單以外的重量級依賴（要引入需先寫 ADR）。
- 專案以 Maven 建置；目前不需要 Node.js，CI 與本機環境也沒有前端工具鏈。
- 所有 API 都經過 Gateway 的 JWT 鑑權；管理端與用戶端使用不同 token（ADR-0006）。

## 選項

| 選項 | 說明 |
|---|---|
| A. React／Vue SPA＋npm 建置（frontend-maven-plugin） | 元件生態完整；但要引入 Node.js、npm 套件與建置流程，屬於重量級依賴，與「簡易」的需求不符 |
| B. 獨立的前端服務（Nginx 映像＋反向代理） | 和 Gateway 分開部署；多一個 workload、一份 K8s manifest，且需要處理 CORS 或代理設定 |
| C. 原生 HTML／CSS／JavaScript（ES modules），放在 Gateway 的 `classpath:/static/console/` | 不需要任何新依賴與建置步驟；與 API 同源，不需要 CORS；隨 Gateway 映像一起部署 |

## 決定

採用 **C**。

- **位置**：`marketing-gateway/src/main/resources/static/console/`，網址 `/console/`（`/console` 轉址到 `/console/index.html`）。頁面本身不需要 token，所有 API 呼叫與一般客戶端一樣經過 `IdentityFilter` 鑑權與限流。
- **寫法**：原生 ES modules（`js/app.js` 是 hash router，`js/pages/*.js` 是各頁面），沒有打包工具、沒有第三方套件。DOM 一律以 `textContent` 建立（`ui.el()`），不使用 `innerHTML`，API 回傳的資料不會被當成 HTML。
- **安全標頭**：`ConsoleFilter` 對 `/console/**` 加上嚴格的 CSP（`script-src 'self'`，不允許 inline script 與 eval；`frame-ancestors 'none'`）、`X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Referrer-Policy: no-referrer`、`Cache-Control: no-cache`。
- **身分**：管理端 token 存在 `sessionStorage`（關閉分頁即清除），可同時保留多個身分並切換，因為活動禁止自審（營運送審、審核主管核准）。local 環境透過 mock-service 的開發用 token API 取得（PLT-006）；其他環境只能貼上既有 token，後台本身不簽發 token。
- **用戶模擬**：同一套後台包含「用戶模擬」頁，以 app token 呼叫 `/api/v1/app/**`（參與、券包、站內信、開啟／點擊回報、訂閱），並透過 `/mock/**` 產生用戶、行為事件與訂單；`/mock/**` 只在 local 有路由，其他環境的對應按鈕會得到 404。
- **開關**：`mkt.gateway.console.enabled`（環境變數 `MKT_GATEWAY_CONSOLE_ENABLED`，預設 `true`）；關閉時 `/console/**` 回 404（`90003`）。

## 後果

- 正面：不增加依賴、建置步驟與部署元件；後台只是 API 的另一個客戶端，權限仍由服務端的角色檢查決定（`@RequireRole`），後台不能繞過任何規則。
- 負面：沒有元件框架，畫面以手寫 DOM 建立，複雜互動（例如規則樹編輯器）的程式碼較長；沒有前端單元測試工具。以 Gateway 整合測試確認頁面與所有模組可以載入（走訪 `import` 關係），以及 CSP 標頭；畫面行為在本機完整環境中以瀏覽器實際操作確認。
- 範圍：這是「簡易」後台，不包含帳號管理、多語系、細部權限選單（依角色隱藏按鈕）；權限不足時顯示服務回傳的 403（`90002`）。
- PRD 9 節第 4 條修改為「完整的管理後台與 App 畫面」不在範圍內，並新增 PLT-014（P1）。
