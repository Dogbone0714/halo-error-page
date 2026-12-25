package io.github.dogbone0714.errorpage.mcp;

import io.github.dogbone0714.errorpage.ErrorPageConfig;
import io.github.dogbone0714.errorpage.ErrorPageRenderer;
import io.github.dogbone0714.errorpage.ErrorPageRule;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatusCode;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;
import run.halo.app.extension.ConfigMap;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.mcpserver.api.McpToolAnnotations;
import run.halo.mcpserver.api.McpToolDefinition;
import run.halo.mcpserver.api.McpToolException;
import run.halo.mcpserver.api.McpToolHandler;
import run.halo.mcpserver.api.McpToolInvocation;
import run.halo.mcpserver.api.McpToolProvider;
import run.halo.mcpserver.api.McpToolResult;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 提供給官方 MCP Server 插件的錯誤頁面工具。
 *
 * <p>MCP Server 會加上插件前綴，例如 {@code get_config} 對外為
 * {@code custom-error-page__get_config}。可使用的工具由存取金鑰的工具白名單控制。</p>
 *
 * <p>此類別不可加上 {@code @Component}，必須由 {@link McpToolConfiguration} 依條件註冊，
 * 否則未安裝 MCP Server 時插件會因找不到 API 類別而無法啟動。</p>
 */
public class ErrorPageMcpToolProvider implements McpToolProvider {

    static final String CONFIG_MAP_NAME = "custom-error-page-configmap";

    private static final String CATEGORY = "錯誤頁面";
    private static final String GROUP_BASIC = "basic";
    private static final String GROUP_PAGES = "pages";
    private static final String CODE_PATTERN = "^([45][0-9]{2}|[45]xx|default)$";
    private static final String CODE_DESCRIPTION =
        "Exact status code (e.g. 404), range (4xx or 5xx) or default.";
    private static final String HTML_DESCRIPTION = "Full HTML document. Available placeholders: "
        + "{{status}} {{reason}} {{title}} {{heading}} {{message}} {{path}} {{siteTitle}} "
        + "{{homeUrl}} {{primaryColor}} {{details}} {{timestamp}} {{requestId}} {{homeButton}} "
        + "{{detailsBlock}}.";
    private static final List<String> TEXT_FIELDS = List.of("title", "heading", "message", "html");
    private static final List<String> SWITCHES =
        List.of("enabled", "showHomeButton", "showDetails");

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final ErrorPageRenderer renderer;
    private final ReactiveExtensionClient client;

    public ErrorPageMcpToolProvider(ErrorPageRenderer renderer, ReactiveExtensionClient client) {
        this.renderer = renderer;
        this.client = client;
    }

    @Override
    public Flux<McpToolDefinition> tools() {
        return Flux.just(getConfig(), previewPage(), setRule(), deleteRule(), updateSettings());
    }

    // ---- 工具定義 ----

    private McpToolDefinition getConfig() {
        var title = "Get error page settings";
        return tool("get_config", title, "取得錯誤頁面設定", "讀取基本設定與所有錯誤頁面規則。")
            .description("Read the site's custom error page settings and all rules. Rules match "
                + "in the order exact code > range (4xx/5xx) > default. Custom HTML is omitted "
                + "(only its length is returned) unless includeHtml=true.")
            .inputSchema(schema(Map.of("includeHtml", property("boolean",
                "Also return the custom HTML of each rule. Defaults to false."))))
            .annotations(McpToolAnnotations.readOnly(title))
            .handler(safe(this::handleGetConfig))
            .build();
    }

    private McpToolDefinition previewPage() {
        var title = "Preview an error page";
        var properties = ruleTextProperties();
        properties.put("status", Map.of("type", "integer", "minimum", 400, "maximum", 599,
            "description", "HTTP status code to preview."));
        properties.put("path", property("string", "Simulated request path."));
        return tool("preview_page", title, "預覽錯誤頁面",
            "產生某個狀態碼的錯誤頁面 HTML，可帶入尚未儲存的草稿。")
            .description("Render the error page HTML for a status code without saving anything. "
                + "With only status/path, renders the saved settings. If any of title, heading, "
                + "message or html is given, renders those values as an unsaved draft instead.")
            .inputSchema(schema(properties, "status"))
            .annotations(McpToolAnnotations.readOnly(title))
            .handler(safe(this::handlePreview))
            .build();
    }

    private McpToolDefinition setRule() {
        var title = "Create or update an error page rule";
        var properties = ruleTextProperties();
        properties.put("code", property("string", CODE_DESCRIPTION));
        properties.put("enabled", property("boolean", "Whether the rule is active."));
        properties.put("mode", Map.of("type", "string",
            "enum", List.of(ErrorPageRule.MODE_BUILTIN, ErrorPageRule.MODE_HTML),
            "description", "builtin uses the built-in style with title/heading/message; html "
                + "serves the custom html. Defaults to html when non-empty html is given."));
        return tool("set_rule", title, "新增或更新錯誤頁面規則",
            "依錯誤碼新增或更新規則，立即對訪客生效。")
            .description("Create the rule for a code, or update it if it exists. Omitted fields "
                + "keep their current value. The change is live for visitors immediately and "
                + "custom HTML, including scripts, is served as is, so use preview_page first.")
            .inputSchema(schema(properties, "code"))
            .annotations(new McpToolAnnotations(false, true, true, false, title))
            .handler(safe(this::handleSetRule))
            .build();
    }

    private McpToolDefinition deleteRule() {
        var title = "Delete an error page rule";
        return tool("delete_rule", title, "刪除錯誤頁面規則", "依錯誤碼刪除規則。")
            .description("Permanently delete the rule for a code. To turn a rule off temporarily, "
                + "use set_rule with enabled=false.")
            .inputSchema(schema(Map.of("code", property("string", CODE_DESCRIPTION)), "code"))
            .annotations(new McpToolAnnotations(false, true, true, false, title))
            .handler(safe(this::handleDeleteRule))
            .build();
    }

    private McpToolDefinition updateSettings() {
        var title = "Update error page settings";
        var properties = new HashMap<String, Object>();
        properties.put("enabled", property("boolean", "Master switch of custom error pages."));
        properties.put("fallbackMode", Map.of("type", "string",
            "enum", List.of(ErrorPageConfig.FALLBACK_BUILTIN, ErrorPageConfig.FALLBACK_THEME),
            "description", "Page for codes without a rule: the built-in page or the theme's."));
        properties.put("primaryColor", property("string", "CSS color, e.g. #4f46e5."));
        properties.put("showHomeButton", property("boolean", "Show the home button."));
        properties.put("showDetails", property("boolean",
            "Show exception details to visitors. Only for debugging."));
        properties.put("excludePaths", Map.of("type", "array", "items", Map.of("type", "string"),
            "description", "Path prefixes never handled by this plugin. Replaces the whole list."));
        return tool("update_settings", title, "更新錯誤頁面基本設定",
            "更新總開關、未設定規則的處理方式、主色、排除路徑等。")
            .description("Update the general error page settings. Omitted fields keep their "
                + "current value. The change is live for visitors immediately.")
            .inputSchema(schema(properties))
            .annotations(new McpToolAnnotations(false, true, true, false, title))
            .handler(safe(this::handleUpdateSettings))
            .build();
    }

    // ---- 處理 ----

    private Mono<McpToolResult> handleGetConfig(McpToolInvocation invocation) {
        boolean includeHtml = Boolean.TRUE.equals(bool(invocation.arguments(), "includeHtml"));
        return client.fetch(ConfigMap.class, CONFIG_MAP_NAME)
            .defaultIfEmpty(new ConfigMap())
            .map(configMap -> configResult(configMap, includeHtml));
    }

    private Mono<McpToolResult> handlePreview(McpToolInvocation invocation) {
        var args = invocation.arguments();
        if (!(args.get("status") instanceof Number number)
            || number.doubleValue() != number.intValue()
            || number.intValue() < 400 || number.intValue() > 599) {
            throw invalid("status must be an integer between 400 and 599");
        }
        var status = HttpStatusCode.valueOf(number.intValue());
        var rawPath = text(args, "path");
        var path = rawPath == null || rawPath.isBlank() ? "/example/not-exist"
            : rawPath.startsWith("/") ? rawPath : "/" + rawPath;

        if (TEXT_FIELDS.stream().anyMatch(args::containsKey)) {
            var html = textOrEmpty(args, "html");
            var draft = new ErrorPageRule(String.valueOf(status.value()), true,
                html.isBlank() ? ErrorPageRule.MODE_BUILTIN : ErrorPageRule.MODE_HTML,
                textOrEmpty(args, "title"), textOrEmpty(args, "heading"),
                textOrEmpty(args, "message"), html);
            return renderer.renderDraft(draft, status, path).map(result ->
                McpToolResult.success(Map.of("status", status.value(), "draft", true,
                    "html", result)));
        }
        return renderer.preview(status, path).map(result -> McpToolResult.success(Map.of(
            "status", status.value(), "draft", false, "matchedRule", result.matched(),
            "enabled", result.enabled(), "mode", result.mode(), "html", result.html())));
    }

    private Mono<McpToolResult> handleSetRule(McpToolInvocation invocation) {
        var args = invocation.arguments();
        var code = ruleCode(args);
        var enabled = bool(args, "enabled");
        var mode = choice(args, "mode", ErrorPageRule.MODE_BUILTIN, ErrorPageRule.MODE_HTML);
        var texts = new LinkedHashMap<String, String>();
        for (var field : TEXT_FIELDS) {
            var value = text(args, field);
            if (value != null) {
                texts.put(field, value);
            }
        }
        return updateGroup(GROUP_PAGES, pages -> {
            var rules = rules(pages);
            int index = indexOf(rules, code);
            ObjectNode rule;
            if (index >= 0) {
                rule = (ObjectNode) rules.get(index);
            } else {
                rule = rules.addObject().put("code", code).put("enabled", true)
                    .put("mode", ErrorPageRule.MODE_BUILTIN);
                TEXT_FIELDS.forEach(field -> rule.put(field, ""));
            }
            texts.forEach(rule::put);
            if (enabled != null) {
                rule.put("enabled", enabled.booleanValue());
            }
            if (mode != null) {
                rule.put("mode", mode);
            } else if (!texts.getOrDefault("html", "").isBlank()) {
                rule.put("mode", ErrorPageRule.MODE_HTML);
            }
            if (ErrorPageRule.MODE_HTML.equals(rule.path("mode").asString(""))
                && rule.path("html").asString("").isBlank()) {
                throw invalid("html must not be blank when mode is html");
            }
        });
    }

    private Mono<McpToolResult> handleDeleteRule(McpToolInvocation invocation) {
        var code = ruleCode(invocation.arguments());
        return updateGroup(GROUP_PAGES, pages -> {
            var rules = rules(pages);
            int index = indexOf(rules, code);
            if (index < 0) {
                throw new McpToolException("NOT_FOUND", "No rule for code " + code);
            }
            rules.remove(index);
        });
    }

    private Mono<McpToolResult> handleUpdateSettings(McpToolInvocation invocation) {
        var args = invocation.arguments();
        var changes = MAPPER.createObjectNode();
        for (var field : SWITCHES) {
            var value = bool(args, field);
            if (value != null) {
                changes.put(field, value.booleanValue());
            }
        }
        var fallback = choice(args, "fallbackMode", ErrorPageConfig.FALLBACK_BUILTIN,
            ErrorPageConfig.FALLBACK_THEME);
        if (fallback != null) {
            changes.put("fallbackMode", fallback);
        }
        var color = text(args, "primaryColor");
        if (color != null) {
            if (!ErrorPageConfig.isValidColor(color)) {
                throw invalid("primaryColor is not a valid CSS color");
            }
            changes.put("primaryColor", color.trim());
        }
        if (args.get("excludePaths") != null) {
            changes.put("excludePaths", String.join("\n", paths(args.get("excludePaths"))));
        }
        if (changes.isEmpty()) {
            throw invalid("Provide at least one setting to update");
        }
        return updateGroup(GROUP_BASIC, basic -> basic.setAll(changes));
    }

    // ---- 設定讀寫 ----

    /**
     * 修改 ConfigMap 中的一個群組，保留其他欄位；遇到同時寫入時重新讀取再試。
     */
    private Mono<McpToolResult> updateGroup(String group, Consumer<ObjectNode> change) {
        return Mono.defer(() -> client.fetch(ConfigMap.class, CONFIG_MAP_NAME)
                .flatMap(configMap -> {
                    applyChange(configMap, group, change);
                    return client.update(configMap);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    var configMap = new ConfigMap();
                    configMap.setMetadata(new Metadata());
                    configMap.getMetadata().setName(CONFIG_MAP_NAME);
                    applyChange(configMap, group, change);
                    return client.create(configMap);
                })))
            .retryWhen(Retry.backoff(3, Duration.ofMillis(100))
                .filter(OptimisticLockingFailureException.class::isInstance))
            .map(configMap -> configResult(configMap, false));
    }

    private static void applyChange(ConfigMap configMap, String group,
        Consumer<ObjectNode> change) {
        var node = readGroup(configMap, group);
        change.accept(node);
        configMap.putDataItem(group, MAPPER.writeValueAsString(node));
    }

    private static ObjectNode readGroup(ConfigMap configMap, String group) {
        var json = configMap.getData() == null ? null : configMap.getData().get(group);
        if (json == null || json.isBlank()) {
            return MAPPER.createObjectNode();
        }
        try {
            if (MAPPER.readTree(json) instanceof ObjectNode node) {
                return node;
            }
        } catch (JacksonException e) {
            // 與「不是物件」相同處理：不可覆寫無法解析的設定
        }
        throw new McpToolException("INVALID_CONFIG",
            "Saved settings group '" + group + "' is not a valid JSON object");
    }

    private static ArrayNode rules(ObjectNode pages) {
        return pages.get("rules") instanceof ArrayNode rules ? rules : pages.putArray("rules");
    }

    private static int indexOf(ArrayNode rules, String code) {
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i) instanceof ObjectNode rule
                && code.equalsIgnoreCase(rule.path("code").asString("").trim())) {
                return i;
            }
        }
        return -1;
    }

    private static McpToolResult configResult(ConfigMap configMap, boolean includeHtml) {
        var config = ErrorPageConfig.from(Map.<String, JsonNode>of(
            GROUP_BASIC, readGroup(configMap, GROUP_BASIC),
            GROUP_PAGES, readGroup(configMap, GROUP_PAGES)));
        var rules = new ArrayList<Map<String, Object>>();
        for (var rule : config.rules()) {
            var item = new LinkedHashMap<String, Object>();
            item.put("code", rule.code());
            item.put("enabled", rule.enabled());
            item.put("mode", rule.isCustomHtml() ? ErrorPageRule.MODE_HTML
                : ErrorPageRule.MODE_BUILTIN);
            item.put("title", rule.title());
            item.put("heading", rule.heading());
            item.put("message", rule.message());
            item.put("htmlLength", rule.html().length());
            if (includeHtml) {
                item.put("html", rule.html());
            }
            rules.add(item);
        }
        var data = new LinkedHashMap<String, Object>();
        data.put("enabled", config.enabled());
        data.put("fallbackMode", config.fallbackMode());
        data.put("primaryColor", config.primaryColor());
        data.put("showHomeButton", config.showHomeButton());
        data.put("showDetails", config.showDetails());
        data.put("excludePaths", config.excludePaths());
        data.put("rules", rules);
        return McpToolResult.success(data);
    }

    // ---- 參數 ----

    private static String ruleCode(Map<String, Object> args) {
        var raw = text(args, "code");
        var code = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!code.matches(CODE_PATTERN)) {
            throw invalid("code must be 400-599, 4xx, 5xx or default");
        }
        return code;
    }

    private static String text(Map<String, Object> args, String name) {
        var value = args.get(name);
        if (value == null || value instanceof String) {
            return (String) value;
        }
        throw invalid(name + " must be a string");
    }

    private static String textOrEmpty(Map<String, Object> args, String name) {
        var value = text(args, name);
        return value == null ? "" : value;
    }

    private static Boolean bool(Map<String, Object> args, String name) {
        var value = args.get(name);
        if (value == null || value instanceof Boolean) {
            return (Boolean) value;
        }
        throw invalid(name + " must be a boolean");
    }

    private static String choice(Map<String, Object> args, String name, String... allowed) {
        var value = text(args, name);
        if (value != null && !List.of(allowed).contains(value)) {
            throw invalid(name + " must be one of " + String.join(", ", allowed));
        }
        return value;
    }

    private static List<String> paths(Object raw) {
        if (!(raw instanceof List<?> list)) {
            throw invalid("excludePaths must be an array of strings");
        }
        var result = new ArrayList<String>();
        for (var item : list) {
            if (!(item instanceof String path) || !path.startsWith("/")
                || path.contains("\n") || path.contains("\r")) {
                throw invalid("Each excludePaths entry must be a path starting with /");
            }
            result.add(path.trim());
        }
        return result;
    }

    private static McpToolException invalid(String message) {
        return new McpToolException("INVALID_ARGUMENT", message);
    }

    // ---- 輔助 ----

    private static McpToolDefinition.Builder tool(String name, String title, String displayTitle,
        String displayDescription) {
        return McpToolDefinition.builder().name(name).title(title).displayTitle(displayTitle)
            .displayDescription(displayDescription).category(CATEGORY)
            // MCP Server 已先依存取金鑰的工具白名單檢查
            .permission(invocation -> Mono.just(true));
    }

    private static McpToolHandler safe(
        Function<McpToolInvocation, Mono<McpToolResult>> handler) {
        return invocation -> Mono.defer(() -> handler.apply(invocation))
            .onErrorResume(McpToolException.class,
                e -> Mono.just(McpToolResult.error(e.code(), e.getMessage())));
    }

    private static Map<String, Object> ruleTextProperties() {
        var properties = new HashMap<String, Object>();
        properties.put("title", property("string", "Browser tab title."));
        properties.put("heading", property("string", "Main heading."));
        properties.put("message", property("string", "Explanation shown below the heading."));
        properties.put("html", property("string", HTML_DESCRIPTION));
        return properties;
    }

    private static Map<String, Object> property(String type, String description) {
        return Map.of("type", type, "description", description);
    }

    private static Map<String, Object> schema(Map<String, Object> properties,
        String... required) {
        return Map.of("type", "object", "properties", properties, "required", List.of(required),
            "additionalProperties", false);
    }
}
