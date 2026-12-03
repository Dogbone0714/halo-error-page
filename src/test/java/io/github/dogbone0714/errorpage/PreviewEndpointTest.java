package io.github.dogbone0714.errorpage;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import run.halo.app.extension.ConfigMap;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.app.plugin.ReactiveSettingFetcher;

class PreviewEndpointTest {

    private WebTestClient client(String basic, String pages) throws Exception {
        var mapper = new ObjectMapper();
        var fetcher = mock(ReactiveSettingFetcher.class);
        when(fetcher.getValues()).thenReturn(Mono.just(Map.<String, JsonNode>of(
            "basic", mapper.readTree(basic), "pages", mapper.readTree(pages))));
        var extensionClient = mock(ReactiveExtensionClient.class);
        var system = new ConfigMap();
        system.putDataItem("basic", "{\"title\":\"Demo Blog\"}");
        when(extensionClient.fetch(any(Class.class), anyString())).thenReturn(Mono.just(system));
        var endpoint = new PreviewEndpoint(new ErrorPageRenderer(fetcher, extensionClient));
        return WebTestClient.bindToRouterFunction(endpoint.errorPagePreviewRouter()).build();
    }

    @Test
    void previewsMatchedCustomHtmlRule() throws Exception {
        client("{}", """
            {"rules":[{"code":"5xx","enabled":true,"mode":"html",
              "html":"<p>{{status}} {{path}} {{siteTitle}}</p>"}]}""")
            .get().uri(PreviewEndpoint.BASE_PATH + "/503?path=/foo")
            .exchange()
            .expectStatus().isOk()
            .expectHeader().valueEquals(PreviewEndpoint.HEADER_MATCHED, "5xx")
            .expectHeader().valueEquals(PreviewEndpoint.HEADER_MODE, "html")
            .expectBody(String.class).isEqualTo("<p>503 /foo Demo Blog</p>");
    }

    @Test
    void previewWorksEvenWhenPluginDisabled() throws Exception {
        client("{\"enabled\":false}", "{}")
            .get().uri(PreviewEndpoint.BASE_PATH + "/404")
            .exchange()
            .expectStatus().isOk()
            .expectHeader().valueEquals(PreviewEndpoint.HEADER_MATCHED, "builtin")
            .expectHeader().valueEquals(PreviewEndpoint.HEADER_ENABLED, "false")
            .expectBody(String.class).value(body ->
                org.assertj.core.api.Assertions.assertThat(body).contains("找不到這個頁面"));
    }

    @Test
    void reportsThemeFallback() throws Exception {
        client("{\"fallbackMode\":\"theme\"}", "{}")
            .get().uri(PreviewEndpoint.BASE_PATH + "/418")
            .exchange()
            .expectStatus().isOk()
            .expectHeader().valueEquals(PreviewEndpoint.HEADER_MATCHED, "theme");
    }

    @Test
    void rejectsInvalidCode() throws Exception {
        var c = client("{}", "{}");
        c.get().uri(PreviewEndpoint.BASE_PATH + "/200").exchange().expectStatus().isBadRequest();
        c.get().uri(PreviewEndpoint.BASE_PATH + "/abc").exchange().expectStatus().isBadRequest();
    }

    @Test
    void summaryListsRules() throws Exception {
        client("{}", "{\"rules\":[{\"code\":\"404\",\"enabled\":true}]}")
            .get().uri(PreviewEndpoint.BASE_PATH)
            .exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.enabled").isEqualTo(true)
            .jsonPath("$.rules[0].code").isEqualTo("404")
            .jsonPath("$.rules[0].mode").isEqualTo("builtin");
    }

    @Test
    void rendersUnsavedDraftHtml() throws Exception {
        client("{\"primaryColor\":\"#123456\"}", "{}")
            .post().uri(PreviewEndpoint.BASE_PATH + "/404/render")
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("mode", "html", "heading", "<b>草稿</b>", "path", "x",
                "html", "{{heading}}|{{status}}|{{path}}|{{primaryColor}}|{{homeButton}}"))
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class).value(body -> org.assertj.core.api.Assertions
                .assertThat(body).startsWith("&lt;b&gt;草稿&lt;/b&gt;|404|/x|#123456|<a "));
    }

    @Test
    void draftInBuiltinModeOverridesTexts() throws Exception {
        client("{}", "{}")
            .post().uri(PreviewEndpoint.BASE_PATH + "/500/render")
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("mode", "builtin", "heading", "修理中"))
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class).value(body -> org.assertj.core.api.Assertions
                .assertThat(body).contains("修理中", "500"));
    }

    @Test
    void summaryIncludesBuiltinTemplateAndRuleContent() throws Exception {
        client("{}", "{\"rules\":[{\"code\":\"404\",\"mode\":\"html\",\"html\":\"<p/>\"}]}")
            .get().uri(PreviewEndpoint.BASE_PATH)
            .exchange()
            .expectBody()
            .jsonPath("$.builtinTemplate").value(v -> org.assertj.core.api.Assertions
                .assertThat((String) v).contains("{{heading}}"))
            .jsonPath("$.rules[0].html").isEqualTo("<p/>");
    }
}
