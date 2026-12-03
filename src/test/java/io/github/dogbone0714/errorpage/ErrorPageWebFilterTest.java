package io.github.dogbone0714.errorpage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import run.halo.app.extension.ConfigMap;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.app.plugin.ReactiveSettingFetcher;

class ErrorPageWebFilterTest {

    private ErrorPageWebFilter filter;

    @BeforeEach
    void setUp() {
        var fetcher = mock(ReactiveSettingFetcher.class);
        when(fetcher.getValues()).thenReturn(Mono.just(Map.<String, JsonNode>of()));
        var client = mock(ReactiveExtensionClient.class);
        var system = new ConfigMap();
        system.putDataItem("basic", "{\"title\":\"Demo Blog\"}");
        when(client.fetch(any(Class.class), anyString())).thenReturn(Mono.just(system));
        filter = new ErrorPageWebFilter(new ErrorPageRenderer(fetcher, client));
    }

    private MockServerWebExchange htmlGet(String path) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(path)
            .accept(MediaType.TEXT_HTML, MediaType.ALL));
    }

    @Test
    void rendersPageForDownstreamException() {
        var exchange = htmlGet("/archives/missing");
        WebFilterChain chain = ex -> Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND));

        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange.getResponse().getHeaders().getContentType())
            .isEqualTo(MediaType.parseMediaType("text/html;charset=UTF-8"));
        assertThat(exchange.getResponse().getBodyAsString().block())
            .contains("找不到這個頁面", "Demo Blog", "/archives/missing");
    }

    @Test
    void unknownExceptionBecomes500() {
        var exchange = htmlGet("/");
        WebFilterChain chain = ex -> Mono.error(new IllegalStateException("x"));
        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();
        assertThat(exchange.getResponse().getStatusCode())
            .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void replacesDirectlyWrittenErrorResponse() {
        var exchange = htmlGet("/private");
        WebFilterChain chain = ex -> {
            var response = ex.getResponse();
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return response.writeWith(Mono.just(response.bufferFactory().wrap("Denied".getBytes())));
        };
        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange.getResponse().getBodyAsString().block())
            .contains("您沒有權限存取此頁面").doesNotContain("Denied");
    }

    @Test
    void ignoresApiAndNonHtmlRequests() {
        WebFilterChain chain = ex -> Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND));

        var api = htmlGet("/apis/foo");
        StepVerifier.create(filter.filter(api, chain))
            .expectError(ResponseStatusException.class).verify();

        var json = MockServerWebExchange.from(MockServerHttpRequest.get("/x")
            .accept(MediaType.APPLICATION_JSON));
        StepVerifier.create(filter.filter(json, chain))
            .expectError(ResponseStatusException.class).verify();
    }

    @Test
    void securityExceptionsPassThrough() {
        WebFilterChain chain = ex -> Mono.error(new AccessDeniedException("no"));
        StepVerifier.create(filter.filter(htmlGet("/post"), chain))
            .expectError(AccessDeniedException.class).verify();
    }

    @Test
    void successfulResponsesUntouched() {
        var exchange = htmlGet("/");
        WebFilterChain chain = ex -> ex.getResponse()
            .writeWith(Mono.just(ex.getResponse().bufferFactory().wrap("ok".getBytes())));
        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();
        assertThat(exchange.getResponse().getBodyAsString().block()).isEqualTo("ok");
    }
}
