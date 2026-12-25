<p align="center">
  <img src="src/main/resources/logo.png" width="96" alt="logo">
</p>

<h1 align="center">Halo 自訂錯誤頁面插件</h1>

<p align="center">
  為 <a href="https://www.halo.run">Halo</a> 部落格自訂 404、403、500 等各種錯誤頁面，<b>優先度高於主題預設的錯誤頁面</b>。
</p>

## 功能

- 自訂任意 HTTP 錯誤碼的頁面：`404`、`403`、`500`、`503`……
- 支援範圍規則 `4xx`、`5xx` 與 `default`，比對順序：**精確代碼 > 範圍 > default**
- 兩種模式：
  - **內建樣式**：只要填標題、訊息，即有響應式、支援深色模式的頁面
  - **完全自訂 HTML**：自己寫整頁 HTML，可使用變數
- 優先於主題：插件在 Halo 安全過濾鏈之前攔截錯誤，主題的 `error/404.html` 等模板不會被使用
- 沒有設定規則的錯誤碼可選擇「使用內建頁面」或「交給主題處理」
- **後台預覽**：在插件詳情頁的「預覽」分頁即時查看任一錯誤碼實際會顯示的頁面，支援桌面／手機寬度切換
- **即時編輯 HTML**：在預覽分頁直接編輯錯誤頁面，右側即時更新，存回設定中的規則
- **MCP 工具**：搭配官方 [MCP Server 插件](https://github.com/halo-dev/plugin-mcp-server)，讓 Claude 等 AI 讀取、預覽與修改錯誤頁面
- 只對瀏覽器的 HTML 頁面請求生效，不影響 `/apis/`、後台 `/console`、使用者中心 `/uc` 等（可自訂排除路徑）

## 安裝

1. 到 [Releases](https://github.com/dogbone0714/halo-error-page/releases) 下載最新的 `halo-error-page-x.y.z.jar`
2. Halo 後台 → 插件 → 安裝 → 上傳 jar
3. 啟用插件後，在插件的「設定」頁籤調整錯誤頁面

需求：Halo **2.26.0** 以上。MCP 工具另需官方 MCP Server 插件 1.3.0 以上，未安裝不影響其他功能。

> 1.3.0 以前的版本在 Halo 2.23 以上會在顯示錯誤頁面時丟出 `NoSuchMethodError`，使該請求一直沒有回應，請更新到 1.4.0。
> Halo 2.20～2.22 請繼續使用 1.3.0。

## 設定說明

### 基本設定

| 欄位 | 說明 |
| --- | --- |
| 啟用自訂錯誤頁面 | 總開關 |
| 未設定規則的錯誤碼 | `使用插件內建的錯誤頁面` 或 `交給主題預設的錯誤頁面處理` |
| 內建頁面主色 | 內建樣式的主題色 |
| 顯示「返回首頁」按鈕 | 內建樣式是否顯示返回首頁 |
| 顯示錯誤詳細資訊 | 顯示例外訊息，建議僅除錯時開啟 |
| 排除路徑 | 以這些前綴開頭的路徑不套用，每行一個 |

### 錯誤頁面規則

每條規則包含：錯誤碼（`404` / `4xx` / `default`…）、是否啟用、模式、網頁標題、主標題、說明訊息、自訂 HTML。

### 後台預覽

Halo 後台 → 插件 → 自訂錯誤頁面 → **預覽** 分頁：

- 選擇或輸入狀態碼（400–599）、模擬的請求路徑
- 顯示套用到哪一條規則、內建樣式或自訂 HTML，以及總開關是否關閉
- 可切換桌面／手機寬度，或「在新分頁開啟」看完整頁面
- 預覽使用**已儲存**的設定，修改設定後請先儲存再按「重新整理」

#### 即時編輯 HTML

在預覽分頁按「**編輯 HTML**」：

- 左邊編輯、右邊即時預覽（停止輸入約 0.3 秒後更新）
- 「儲存到規則」可選精確代碼、`4xx`/`5xx`、`default`，或現有規則；沒有的規則會新增
- 可切換「自訂 HTML」或「內建樣式」模式，並編輯網頁標題、主標題、說明訊息
- 點變數標籤即可插入 `{{status}}` 等變數；「以內建模板為起點」可載入內建頁面原始碼再修改
- 編輯器使用 CodeMirror：HTML／CSS／JS 語法高亮、行號、自動補上結尾標籤、括號配對、程式碼摺疊、搜尋（`Ctrl+F`），`{{變數}}` 會特別標示
- 編輯器支援 Tab 縮排；`Ctrl+S`／`⌘+S` 儲存；未儲存就離開會提醒
- 預覽中的腳本在隔離的 iframe 執行，無法存取後台登入資訊

預覽 API（需要「插件管理」權限）：

```
GET /apis/console.api.errorpage.dogbone0714.github.io/v1alpha1/previews          # 規則摘要
GET /apis/console.api.errorpage.dogbone0714.github.io/v1alpha1/previews/{code}   # 預覽 HTML，可加 ?path=/xxx
POST /apis/console.api.errorpage.dogbone0714.github.io/v1alpha1/previews/{code}/render
     # 以草稿產生 HTML，body：{"mode":"html","title":"","heading":"","message":"","html":"...","path":"/x"}
```

### 自訂 HTML 可用變數

| 變數 | 說明 |
| --- | --- |
| `{{status}}` | 狀態碼，例如 `404` |
| `{{reason}}` | 英文原因，例如 `Not Found` |
| `{{title}}` | 網頁標題 |
| `{{heading}}` | 主標題 |
| `{{message}}` | 說明訊息 |
| `{{path}}` | 請求路徑 |
| `{{siteTitle}}` | 網站標題 |
| `{{homeUrl}}` | 首頁網址 |
| `{{primaryColor}}` | 設定的主色 |
| `{{details}}` | 錯誤詳細資訊（需開啟「顯示錯誤詳細資訊」） |
| `{{timestamp}}` | 發生時間 |
| `{{requestId}}` | 請求 ID |
| `{{homeButton}}` | 「返回首頁」按鈕 HTML（依設定，未經跳脫） |
| `{{detailsBlock}}` | 錯誤詳細資訊區塊 HTML（依設定，未經跳脫） |

除 `{{homeButton}}`、`{{detailsBlock}}` 外，所有變數值都已做 HTML 跳脫。

範例：

```html
<!DOCTYPE html>
<html lang="zh-Hant">
<head><meta charset="UTF-8"><title>{{title}} - {{siteTitle}}</title></head>
<body style="text-align:center;padding:80px;font-family:sans-serif">
  <h1 style="font-size:96px;color:{{primaryColor}}">{{status}}</h1>
  <h2>{{heading}}</h2>
  <p>{{message}}</p>
  <a href="{{homeUrl}}">回到 {{siteTitle}}</a>
</body>
</html>
```

## MCP 工具

安裝並啟用官方 [MCP Server 插件](https://github.com/halo-dev/plugin-mcp-server)後，本插件會自動提供以下工具：

| 工具 | 用途 | 類型 |
| --- | --- | --- |
| `custom-error-page__get_config` | 讀取基本設定與所有規則 | 唯讀 |
| `custom-error-page__preview_page` | 產生錯誤頁面 HTML，可帶入未儲存的草稿 | 唯讀 |
| `custom-error-page__set_rule` | 新增或更新規則 | 寫入 |
| `custom-error-page__delete_rule` | 刪除規則 | 寫入 |
| `custom-error-page__update_settings` | 更新總開關、主色、排除路徑等 | 寫入 |

新工具**不會**自動加入既有的存取金鑰：請到 Halo 後台的「MCP 服務」編輯金鑰，勾選「自訂錯誤頁面」下的工具並儲存。
寫入會立即對訪客生效，且 `set_rule` 可在網站上放入任意 HTML（含腳本），請只授權給信任的用戶端。

## 開發

需要 JDK 21、Node.js 20+ 與 pnpm。

```bash
./gradlew build
```

Gradle 會先在 `ui/` 執行 `pnpm install` 與 `pnpm build`（產出到 `src/main/resources/console/`），再打包插件。產出的插件位於 `build/libs/`。也可以使用 `./gradlew haloServer` 啟動含此插件的 Halo 開發環境（需要 Docker）。

推送到 `main` 時，GitHub Actions 會自動建置並以 `gradle.properties` 中的 `version` 建立（或更新）對應的 Release，附上 jar 檔。發布新版本只要修改 `version` 後推送即可。

## 授權

[GPL-3.0](LICENSE)
