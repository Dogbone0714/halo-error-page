package io.github.dogbone0714.errorpage;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.function.Supplier;
import org.reactivestreams.Publisher;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.lang.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.security.BeforeSecurityWebFilter;

/**
 * 在 Halo 安全過濾鏈之前攔截錯誤，讓插件的錯誤頁面優先於主題預設的錯誤頁面。
 *
 * <ul>
 *   <li>下游拋出的例外（例如找不到文章、找不到路由）會在送到 Halo 的主題錯誤處理器之前被攔截。</li>
 *   <li>下游直接寫出的錯誤回應（例如安全機制回傳的 403）會透過回應裝飾器替換內容。</li>
 * </ul>
 */
@Component
public class ErrorPageWebFilter implements BeforeSecurityWebFilter {

    private static final MediaType TEXT_HTML_UTF8 =
        new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);

    private final ErrorPageRenderer renderer;

    public ErrorPageWebFilter(ErrorPageRenderer renderer) {
        this.renderer = renderer;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!isHtmlPageRequest(exchange.getRequest())) {
            return chain.filter(exchange);
        }
        var decorated = new ErrorPageResponseDecorator(exchange, renderer);
        var mutated = exchange.mutate().response(decorated).build();
        return chain.filter(mutated)
            .onErrorResume(ex -> {
                var response = exchange.getResponse();
                HttpStatusCode status = resolveStatus(ex);
                if (status == null || response.isCommitted()) {
                    return Mono.error(ex);
                }
                return renderer.render(exchange, status, ex)
                    .map(Optional::of)
                    .defaultIfEmpty(Optional.empty())
                    .flatMap(html -> html
                        .map(h -> writeHtml(response, status, h))
                        .orElseGet(() -> Mono.error(ex)));
            });
    }

    static boolean isHtmlPageRequest(ServerHttpRequest request) {
        var method = request.getMethod();
        if (!HttpMethod.GET.equals(method) && !HttpMethod.HEAD.equals(method)) {
            return false;
        }
        var accept = request.getHeaders().getFirst(HttpHeaders.ACCEPT);
        if (accept == null || accept.isBlank()) {
            return false;
        }
        try {
            return MediaType.parseMediaTypes(accept).stream()
                .anyMatch(mt -> "text".equalsIgnoreCase(mt.getType())
                    && "html".equalsIgnoreCase(mt.getSubtype()));
        } catch (InvalidMediaTypeException e) {
            return false;
        }
    }

    /**
     * 解析例外對應的 HTTP 狀態碼。回傳 null 表示不處理（交給 Halo 原本的流程）。
     */
    @Nullable
    static HttpStatusCode resolveStatus(Throwable ex) {
        if (ex instanceof AccessDeniedException || ex instanceof AuthenticationException) {
            // 交給 Spring Security 處理（例如導向登入頁）
            return null;
        }
        if (ex instanceof ErrorResponse errorResponse) {
            return errorResponse.getStatusCode();
        }
        var annotation =
            AnnotatedElementUtils.findMergedAnnotation(ex.getClass(), ResponseStatus.class);
        if (annotation != null) {
            return annotation.code();
        }
        return HttpStatus.INTERNAL_SERVER_ERROR;
    }

    static Mono<Void> writeHtml(ServerHttpResponse response, HttpStatusCode status, String html) {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        response.setStatusCode(status);
        var headers = response.getHeaders();
        headers.remove(HttpHeaders.CONTENT_ENCODING);
        headers.remove(HttpHeaders.ETAG);
        headers.remove(HttpHeaders.LAST_MODIFIED);
        headers.setContentType(TEXT_HTML_UTF8);
        headers.setContentLength(bytes.length);
        headers.setCacheControl("no-store");
        return response.writeWith(Mono.fromSupplier(() -> response.bufferFactory().wrap(bytes)));
    }

    /**
     * 當下游直接寫出錯誤狀態碼的回應時，以自訂錯誤頁面替換內容。
     */
    static final class ErrorPageResponseDecorator extends ServerHttpResponseDecorator {

        private final ServerWebExchange exchange;

        private final ErrorPageRenderer renderer;

        ErrorPageResponseDecorator(ServerWebExchange exchange, ErrorPageRenderer renderer) {
            super(exchange.getResponse());
            this.exchange = exchange;
            this.renderer = renderer;
        }

        @Override
        public Mono<Void> writeWith(Publisher<? extends DataBuffer> body) {
            return replaceIfError(() -> super.writeWith(body),
                () -> Flux.from(body).doOnNext(DataBufferUtils::release).then());
        }

        @Override
        public Mono<Void> writeAndFlushWith(
            Publisher<? extends Publisher<? extends DataBuffer>> body) {
            return replaceIfError(() -> super.writeAndFlushWith(body),
                () -> Flux.from(body).concatMap(Flux::from)
                    .doOnNext(DataBufferUtils::release).then());
        }

        @Override
        public Mono<Void> setComplete() {
            return replaceIfError(super::setComplete, Mono::empty);
        }

        private Mono<Void> replaceIfError(Supplier<Mono<Void>> original,
            Supplier<Mono<Void>> discardOriginal) {
            HttpStatusCode status = getStatusCode();
            if (status == null || !status.isError() || isCommitted()) {
                return original.get();
            }
            return renderer.render(exchange, status, null)
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty())
                .flatMap(html -> {
                    if (html.isEmpty()) {
                        return original.get();
                    }
                    return discardOriginal.get()
                        .then(writeHtml(getDelegate(), status, html.get()));
                });
        }
    }
}
