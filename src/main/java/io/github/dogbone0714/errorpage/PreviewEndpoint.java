package io.github.dogbone0714.errorpage;

import static org.springframework.web.reactive.function.server.RequestPredicates.GET;
import static org.springframework.web.reactive.function.server.RequestPredicates.POST;
import static org.springframework.web.reactive.function.server.RouterFunctions.route;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

/**
 * 後台預覽錯誤頁面的 API。
 *
 * <ul>
 *   <li>{@code GET /apis/console.api.errorpage.dogbone0714.github.io/v1alpha1/previews}：目前規則摘要</li>
 *   <li>{@code GET .../previews/{code}?path=/xxx}：回傳該錯誤碼實際會顯示的 HTML</li>
 *   <li>{@code POST .../previews/{code}/render}：以尚未儲存的草稿（JSON）產生 HTML，供即時編輯使用</li>
 * </ul>
 *
 * <p>權限由 {@code extensions/roleTemplate.yaml} 控制，預設併入「插件管理」權限。</p>
 */
@Configuration
public class PreviewEndpoint {

    static final String BASE_PATH =
        "/apis/console.api.errorpage.dogbone0714.github.io/v1alpha1/previews";

    static final String HEADER_MATCHED = "X-Error-Page-Matched";
    static final String HEADER_ENABLED = "X-Error-Page-Enabled";
    static final String HEADER_MODE = "X-Error-Page-Mode";

    private final ErrorPageRenderer renderer;

    public PreviewEndpoint(ErrorPageRenderer renderer) {
        this.renderer = renderer;
    }

    @Bean
    RouterFunction<ServerResponse> errorPagePreviewRouter() {
        return route(GET(BASE_PATH), this::summary)
            .andRoute(GET(BASE_PATH + "/{code}"), this::preview)
            .andRoute(POST(BASE_PATH + "/{code}/render"), this::renderDraft);
    }

    Mono<ServerResponse> summary(ServerRequest request) {
        return renderer.loadConfig().flatMap(config -> {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("enabled", config.enabled());
            body.put("fallbackMode", config.fallbackMode());
            body.put("primaryColor", config.primaryColor());
            body.put("builtinTemplate", ErrorPageRenderer.BUILTIN_TEMPLATE);
            body.put("rules", config.rules().stream().map(rule -> {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("code", rule.code());
                r.put("enabled", rule.enabled());
                r.put("mode", rule.isCustomHtml() ? ErrorPageRule.MODE_HTML
                    : ErrorPageRule.MODE_BUILTIN);
                r.put("title", rule.title());
                r.put("heading", rule.heading());
                r.put("message", rule.message());
                r.put("html", rule.html());
                return r;
            }).toList());
            return ServerResponse.ok().contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        });
    }

    /**
     * 即時編輯用的草稿內容。
     */
    record Draft(String mode, String title, String heading, String message, String html,
                 String path) {
    }

    Mono<ServerResponse> renderDraft(ServerRequest request) {
        int code = parseCode(request);
        if (code < 0) {
            return badCode();
        }
        return request.bodyToMono(Draft.class)
            .defaultIfEmpty(new Draft(null, null, null, null, null, null))
            .flatMap(draft -> {
                String mode = ErrorPageRule.MODE_HTML.equalsIgnoreCase(draft.mode())
                    ? ErrorPageRule.MODE_HTML : ErrorPageRule.MODE_BUILTIN;
                var rule = new ErrorPageRule(String.valueOf(code), true, mode,
                    nullToEmpty(draft.title()), nullToEmpty(draft.heading()),
                    nullToEmpty(draft.message()), nullToEmpty(draft.html()));
                return renderer.renderDraft(rule, HttpStatusCode.valueOf(code),
                    normalizePath(draft.path()));
            })
            .flatMap(html -> ServerResponse.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .header("Cache-Control", "no-store")
                .bodyValue(html));
    }

    private static int parseCode(ServerRequest request) {
        try {
            int code = Integer.parseInt(request.pathVariable("code"));
            return code >= 400 && code <= 599 ? code : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static Mono<ServerResponse> badCode() {
        return ServerResponse.badRequest().contentType(MediaType.TEXT_PLAIN)
            .bodyValue("狀態碼必須介於 400 到 599 之間");
    }

    private static String normalizePath(String path) {
        if (path == null || path.isBlank()) {
            return "/example/not-exist";
        }
        return path.startsWith("/") ? path : "/" + path;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    Mono<ServerResponse> preview(ServerRequest request) {
        int code = parseCode(request);
        if (code < 0) {
            return badCode();
        }
        String path = normalizePath(request.queryParam("path").orElse(null));
        return renderer.preview(HttpStatusCode.valueOf(code), path)
            .flatMap(result -> ServerResponse.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .header("Cache-Control", "no-store")
                .header(HEADER_MATCHED, result.matched())
                .header(HEADER_ENABLED, String.valueOf(result.enabled()))
                .header(HEADER_MODE, result.mode())
                .bodyValue(result.html()));
    }
}
