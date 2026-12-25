package io.github.dogbone0714.errorpage;

import static io.github.dogbone0714.errorpage.PlaceholderTemplate.escapeHtml;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import run.halo.app.extension.ConfigMap;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.app.plugin.ReactiveSettingFetcher;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 依設定產生錯誤頁面的 HTML。
 */
@Component
public class ErrorPageRenderer {

    private static final Logger log = LoggerFactory.getLogger(ErrorPageRenderer.class);

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    static final String BUILTIN_TEMPLATE = loadBuiltinTemplate();

    private final ReactiveSettingFetcher settingFetcher;

    private final ReactiveExtensionClient client;

    public ErrorPageRenderer(ReactiveSettingFetcher settingFetcher,
        ReactiveExtensionClient client) {
        this.settingFetcher = settingFetcher;
        this.client = client;
    }

    /**
     * 產生錯誤頁面。若此錯誤不應由插件處理（停用、排除路徑、或交給主題處理），回傳空的 Mono。
     */
    public Mono<String> render(ServerWebExchange exchange, HttpStatusCode status,
        @Nullable Throwable error) {
        if (status == null || !status.isError()) {
            return Mono.empty();
        }
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        return loadConfig()
            .filter(config -> config.enabled() && !config.isExcluded(path))
            .flatMap(config -> {
                Optional<ErrorPageRule> rule = config.findRule(status);
                if (rule.isEmpty() && !config.fallbackToBuiltin()) {
                    return Mono.empty();
                }
                return siteTitle().map(siteTitle -> build(config, rule.orElse(null), status,
                    path, siteTitle, exchange.getRequest().getId(), error));
            })
            .onErrorResume(e -> {
                log.warn("Failed to render custom error page for status {}", status, e);
                return Mono.empty();
            });
    }

    /**
     * 後台預覽：使用目前已儲存的設定產生錯誤頁面，不受總開關與排除路徑影響。
     *
     * @param status 要預覽的狀態碼
     * @param path   模擬的請求路徑
     */
    public Mono<PreviewResult> preview(HttpStatusCode status, String path) {
        return loadConfig().zipWith(siteTitle()).map(tuple -> {
            var config = tuple.getT1();
            var siteTitle = tuple.getT2();
            var rule = config.findRule(status);
            String matched;
            if (rule.isPresent()) {
                matched = rule.get().code();
            } else if (config.fallbackToBuiltin()) {
                matched = PreviewResult.MATCHED_BUILTIN;
            } else {
                matched = PreviewResult.MATCHED_THEME;
            }
            Throwable sample = config.showDetails()
                ? new IllegalStateException("這是預覽用的範例錯誤訊息") : null;
            String html = PreviewResult.MATCHED_THEME.equals(matched)
                ? themeNotice(status, config)
                : build(config, rule.orElse(null), status, path, siteTitle, "preview", sample);
            return new PreviewResult(html, matched, config.enabled(),
                rule.map(ErrorPageRule::isCustomHtml).orElse(false)
                    ? ErrorPageRule.MODE_HTML : ErrorPageRule.MODE_BUILTIN);
        });
    }

    /**
     * 後台即時編輯：以尚未儲存的草稿規則產生頁面，其餘（主色、網站標題等）沿用已儲存的設定。
     */
    public Mono<String> renderDraft(ErrorPageRule draft, HttpStatusCode status, String path) {
        return loadConfig().zipWith(siteTitle()).map(tuple -> {
            var config = tuple.getT1();
            Throwable sample = config.showDetails()
                ? new IllegalStateException("這是預覽用的範例錯誤訊息") : null;
            return build(config, draft, status, path, tuple.getT2(), "preview", sample);
        });
    }

    private static String themeNotice(HttpStatusCode status, ErrorPageConfig config) {
        return """
            <!DOCTYPE html><html lang="zh-Hant"><head><meta charset="UTF-8">
            <style>body{margin:0;display:flex;align-items:center;justify-content:center;
            height:100vh;font-family:sans-serif;color:#475569;background:#f8fafc;text-align:center}
            b{color:%s}</style></head><body><div><p style="font-size:48px;margin:0"><b>%d</b></p>
            <p>此錯誤碼沒有符合的自訂規則，<br>目前設定為「交給主題預設的錯誤頁面處理」。</p>
            </div></body></html>""".formatted(escapeHtml(config.primaryColor()), status.value());
    }

    /**
     * 預覽結果。
     *
     * @param html    產生的 HTML
     * @param matched 符合的規則代碼，或 builtin / theme
     * @param enabled 插件總開關是否啟用
     * @param mode    builtin 或 html
     */
    public record PreviewResult(String html, String matched, boolean enabled, String mode) {
        public static final String MATCHED_BUILTIN = "builtin";
        public static final String MATCHED_THEME = "theme";
    }

    Mono<ErrorPageConfig> loadConfig() {
        return settingFetcher.getSettingValues()
            .map(ErrorPageConfig::from)
            .defaultIfEmpty(ErrorPageConfig.defaults())
            .onErrorResume(e -> {
                log.warn("Failed to load error page settings, using defaults", e);
                return Mono.just(ErrorPageConfig.defaults());
            });
    }

    private Mono<String> siteTitle() {
        return client.fetch(ConfigMap.class, "system")
            .mapNotNull(cm -> cm.getData() == null ? null : cm.getData().get("basic"))
            .map(json -> {
                try {
                    return MAPPER.readTree(json).path("title").asString("");
                } catch (JacksonException e) {
                    return "";
                }
            })
            .onErrorReturn("")
            .defaultIfEmpty("");
    }

    static String build(ErrorPageConfig config, @Nullable ErrorPageRule rule,
        HttpStatusCode status, String path, String siteTitle, String requestId,
        @Nullable Throwable error) {
        int code = status.value();
        var defaults = DefaultMessages.of(code);
        String heading = rule != null && notBlank(rule.heading()) ? rule.heading()
            : defaults.heading();
        String message = rule != null && notBlank(rule.message()) ? rule.message()
            : defaults.message();
        String title = rule != null && notBlank(rule.title()) ? rule.title()
            : code + " - " + heading;
        HttpStatus resolved = HttpStatus.resolve(code);
        String reason = resolved != null ? resolved.getReasonPhrase() : "Error";
        String details = config.showDetails() && error != null
            ? error.getClass().getName() + ": " + Optional.ofNullable(error.getMessage())
            .orElse("")
            : "";

        Map<String, String> values = new HashMap<>();
        values.put("status", String.valueOf(code));
        values.put("reason", escapeHtml(reason));
        values.put("title", escapeHtml(title));
        values.put("heading", escapeHtml(heading));
        values.put("message", escapeHtml(message));
        values.put("path", escapeHtml(path));
        values.put("siteTitle", escapeHtml(siteTitle));
        values.put("homeUrl", "/");
        values.put("primaryColor", escapeHtml(config.primaryColor()));
        values.put("details", escapeHtml(details));
        values.put("timestamp", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        values.put("requestId", escapeHtml(requestId));

        values.put("detailsBlock", details.isEmpty() ? ""
            : "<pre class=\"details\">" + escapeHtml(details) + "</pre>");
        values.put("homeButton", config.showHomeButton()
            ? "<a class=\"btn btn-primary\" href=\"/\">返回首頁</a>" : "");
        if (rule != null && rule.isCustomHtml()) {
            return PlaceholderTemplate.render(rule.html(), values);
        }
        return PlaceholderTemplate.render(BUILTIN_TEMPLATE, values);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String loadBuiltinTemplate() {
        try (InputStream in = ErrorPageRenderer.class.getClassLoader()
            .getResourceAsStream("error-page/default.html")) {
            if (in == null) {
                throw new IllegalStateException("Built-in error page template not found");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
