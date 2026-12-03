package io.github.dogbone0714.errorpage;

import static org.springframework.web.reactive.function.server.RequestPredicates.GET;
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
            .andRoute(GET(BASE_PATH + "/{code}"), this::preview);
    }

    Mono<ServerResponse> summary(ServerRequest request) {
        return renderer.loadConfig().flatMap(config -> {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("enabled", config.enabled());
            body.put("fallbackMode", config.fallbackMode());
            body.put("rules", config.rules().stream().map(rule -> Map.of(
                "code", rule.code(),
                "enabled", rule.enabled(),
                "mode", rule.isCustomHtml() ? ErrorPageRule.MODE_HTML
                    : ErrorPageRule.MODE_BUILTIN)).toList());
            return ServerResponse.ok().contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        });
    }

    Mono<ServerResponse> preview(ServerRequest request) {
        int code;
        try {
            code = Integer.parseInt(request.pathVariable("code"));
        } catch (NumberFormatException e) {
            code = -1;
        }
        if (code < 400 || code > 599) {
            return ServerResponse.badRequest().contentType(MediaType.TEXT_PLAIN)
                .bodyValue("狀態碼必須介於 400 到 599 之間");
        }
        String path = request.queryParam("path")
            .filter(p -> !p.isBlank())
            .map(p -> p.startsWith("/") ? p : "/" + p)
            .orElse("/example/not-exist");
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
