package io.github.dogbone0714.errorpage.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.dogbone0714.errorpage.ErrorPageRenderer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import reactor.core.publisher.Mono;
import run.halo.app.extension.ConfigMap;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.app.plugin.ReactiveSettingFetcher;
import run.halo.mcpserver.api.McpToolInvocation;
import run.halo.mcpserver.api.McpToolResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ErrorPageMcpToolProviderTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private ReactiveExtensionClient client;
    private ConfigMap configMap;
    private ErrorPageMcpToolProvider provider;

    @BeforeEach
    void setUp() {
        configMap = new ConfigMap();
        configMap.putDataItem("basic", "{\"enabled\":true,\"custom\":\"keep\"}");
        configMap.putDataItem("pages", """
            {"rules":[{"code":"404","enabled":true,"mode":"builtin","title":"T","heading":"H",
            "message":"M","html":"","extra":"keep"}]}""");
        client = mock(ReactiveExtensionClient.class);
        when(client.fetch(ConfigMap.class, "custom-error-page-configmap"))
            .thenAnswer(i -> Mono.just(configMap));
        when(client.fetch(ConfigMap.class, "system")).thenReturn(Mono.empty());
        when(client.update(any(ConfigMap.class))).thenAnswer(i -> Mono.just(i.getArgument(0)));
        var fetcher = mock(ReactiveSettingFetcher.class);
        when(fetcher.getSettingValues()).thenReturn(Mono.just(Map.of()));
        provider = new ErrorPageMcpToolProvider(new ErrorPageRenderer(fetcher, client), client);
    }

    private McpToolResult call(String tool, Map<String, Object> args) {
        var definition = provider.tools().filter(t -> t.name().equals(tool)).blockFirst();
        assertThat(definition).isNotNull();
        return definition.handler().execute(new McpToolInvocation(tool, args)).block();
    }

    private void assertError(String code, String tool, Map<String, Object> args) {
        assertThat(call(tool, args).error()).isTrue();
        assertThat(call(tool, args).textContent()).startsWith(code + ":");
        verify(client, never()).update(any(ConfigMap.class));
    }

    private JsonNode saved(String group) {
        return MAPPER.readTree(configMap.getData().get(group));
    }

    @Test
    void exposesTools() {
        assertThat(provider.tools().map(t -> t.name()).collectList().block()).containsExactly(
            "get_config", "preview_page", "set_rule", "delete_rule", "update_settings");
    }

    @Test
    void getConfigOmitsHtmlUnlessRequested() {
        call("set_rule", Map.of("code", "500", "html", "<p>x</p>"));
        assertThat(call("get_config", Map.of()).structuredContent().toString())
            .contains("404", "htmlLength=8").doesNotContain("<p>x</p>");
        assertThat(call("get_config", Map.of("includeHtml", true)).structuredContent().toString())
            .contains("<p>x</p>");
    }

    @Test
    void setRuleKeepsOmittedAndUnknownFields() {
        call("set_rule", Map.of("code", "404", "heading", "新標題"));
        var rule = saved("pages").path("rules").path(0);
        assertThat(rule.path("heading").asString()).isEqualTo("新標題");
        assertThat(rule.path("title").asString()).isEqualTo("T");
        assertThat(rule.path("extra").asString()).isEqualTo("keep");
    }

    @Test
    void setRuleAddsNewRuleAndInfersHtmlMode() {
        call("set_rule", Map.of("code", "5XX", "html", "<p>{{status}}</p>"));
        var rules = saved("pages").path("rules");
        assertThat(rules.size()).isEqualTo(2);
        assertThat(rules.path(1).path("code").asString()).isEqualTo("5xx");
        assertThat(rules.path(1).path("mode").asString()).isEqualTo("html");
        assertThat(rules.path(1).path("enabled").asBoolean()).isTrue();
    }

    @Test
    void setRuleRejectsInvalidInput() {
        assertError("INVALID_ARGUMENT", "set_rule", Map.of("code", "200"));
        assertError("INVALID_ARGUMENT", "set_rule", Map.of("code", "404", "mode", "html"));
        assertError("INVALID_ARGUMENT", "set_rule", Map.of("code", "404", "enabled", "yes"));
    }

    @Test
    void deleteRule() {
        assertError("NOT_FOUND", "delete_rule", Map.of("code", "500"));
        call("delete_rule", Map.of("code", "404"));
        assertThat(saved("pages").path("rules").size()).isZero();
    }

    @Test
    void updateSettingsKeepsOtherValues() {
        call("update_settings", Map.of("fallbackMode", "theme",
            "excludePaths", List.of("/apis/", "/console")));
        var basic = saved("basic");
        assertThat(basic.path("fallbackMode").asString()).isEqualTo("theme");
        assertThat(basic.path("excludePaths").asString()).isEqualTo("/apis/\n/console");
        assertThat(basic.path("custom").asString()).isEqualTo("keep");
    }

    @Test
    void updateSettingsRejectsInvalidInput() {
        assertError("INVALID_ARGUMENT", "update_settings", Map.of());
        assertError("INVALID_ARGUMENT", "update_settings", Map.of("fallbackMode", "x"));
        assertError("INVALID_ARGUMENT", "update_settings", Map.of("primaryColor", "red;}"));
        assertError("INVALID_ARGUMENT", "update_settings",
            Map.of("excludePaths", List.of("apis")));
    }

    @Test
    void refusesToOverwriteCorruptSettings() {
        configMap.putDataItem("pages", "{oops");
        assertError("INVALID_CONFIG", "set_rule", Map.of("code", "404", "heading", "x"));
    }

    @Test
    void retriesOnConflict() {
        when(client.update(any(ConfigMap.class)))
            .thenReturn(Mono.error(new OptimisticLockingFailureException("conflict")))
            .thenAnswer(i -> Mono.just(i.getArgument(0)));
        assertThat(call("set_rule", Map.of("code", "500", "heading", "x")).error()).isFalse();
        verify(client, times(2)).update(any(ConfigMap.class));
    }

    @Test
    void previewsSavedPageAndDraft() {
        var saved = call("preview_page", Map.of("status", 404)).structuredContent();
        assertThat(saved.get("html").toString()).contains("找不到這個頁面");

        var args = new HashMap<String, Object>(
            Map.of("status", 503, "path", "/a", "html", "<b>{{status}} {{path}}</b>"));
        assertThat(call("preview_page", args).structuredContent().get("html"))
            .isEqualTo("<b>503 /a</b>");
        assertError("INVALID_ARGUMENT", "preview_page", Map.of("status", 200));
    }
}
