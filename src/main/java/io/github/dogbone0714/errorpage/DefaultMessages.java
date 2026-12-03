package io.github.dogbone0714.errorpage;

import java.util.Map;

/**
 * 內建的錯誤碼預設文字。
 */
final class DefaultMessages {

    record Text(String heading, String message) {
    }

    private static final Map<Integer, Text> TEXTS = Map.ofEntries(
        Map.entry(400, new Text("請求有誤", "伺服器無法理解這個請求，請檢查網址或參數是否正確。")),
        Map.entry(401, new Text("需要登入", "請先登入後再存取此頁面。")),
        Map.entry(403, new Text("您沒有權限存取此頁面", "如果您認為這是個錯誤，請聯絡網站管理員。")),
        Map.entry(404, new Text("找不到這個頁面", "您要找的頁面可能已被移除、更名，或暫時無法使用。")),
        Map.entry(405, new Text("不允許的請求方法", "此頁面不支援這種請求方式。")),
        Map.entry(408, new Text("請求逾時", "伺服器等待請求的時間過長，請重新整理後再試。")),
        Map.entry(410, new Text("頁面已不存在", "這個頁面已被永久移除。")),
        Map.entry(413, new Text("請求內容過大", "送出的內容超過伺服器允許的大小。")),
        Map.entry(429, new Text("請求過於頻繁", "您的操作太頻繁了，請稍候片刻再試。")),
        Map.entry(500, new Text("伺服器發生錯誤", "我們正在處理這個問題，請稍後再試。")),
        Map.entry(502, new Text("閘道錯誤", "上游伺服器回應異常，請稍後再試。")),
        Map.entry(503, new Text("服務暫時無法使用", "網站正在維護或暫時過載，請稍後再試。")),
        Map.entry(504, new Text("閘道逾時", "上游伺服器回應逾時，請稍後再試。"))
    );

    private DefaultMessages() {
    }

    static Text of(int status) {
        var text = TEXTS.get(status);
        if (text != null) {
            return text;
        }
        if (status >= 500) {
            return new Text("伺服器發生錯誤", "伺服器暫時無法完成您的請求，請稍後再試。");
        }
        return new Text("無法處理這個請求", "請求發生錯誤，請檢查網址是否正確。");
    }
}
