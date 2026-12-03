package io.github.dogbone0714.errorpage;

import static io.github.dogbone0714.errorpage.PlaceholderTemplate.escapeHtml;

import com.fasterxml.jackson.databind.ObjectMapper;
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

/**
 * 依設定產生錯誤頁面的 HTML。
 */
@Component
public class ErrorPageRenderer {

    private static final Logger log = LoggerFactory.getLogger(ErrorPageRenderer.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();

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

    Mono<ErrorPageConfig> loadConfig() {
        return settingFetcher.getValues()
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
                    return MAPPER.readTree(json).path("title").asText("");
                } catch (IOException e) {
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

        if (rule != null && rule.isCustomHtml()) {
            return PlaceholderTemplate.render(rule.html(), values);
        }
        values.put("detailsBlock", details.isEmpty() ? ""
            : "<pre class=\"details\">" + escapeHtml(details) + "</pre>");
        values.put("homeButton", config.showHomeButton()
            ? "<a class=\"btn btn-primary\" href=\"/\">返回首頁</a>" : "");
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
