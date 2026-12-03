package io.github.dogbone0714.errorpage;

/**
 * 單一錯誤頁面規則。
 *
 * @param code    錯誤碼，可為精確代碼（404）、範圍（4xx、5xx）或 default
 * @param enabled 是否啟用
 * @param mode    builtin（內建樣式）或 html（完全自訂 HTML）
 * @param title   網頁標題
 * @param heading 主標題
 * @param message 說明訊息
 * @param html    自訂 HTML
 */
public record ErrorPageRule(String code, boolean enabled, String mode, String title,
                            String heading, String message, String html) {

    public static final String MODE_BUILTIN = "builtin";
    public static final String MODE_HTML = "html";

    public boolean isCustomHtml() {
        return MODE_HTML.equalsIgnoreCase(mode) && html != null && !html.isBlank();
    }
}
