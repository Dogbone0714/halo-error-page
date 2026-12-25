package io.github.dogbone0714.errorpage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatusCode;
import tools.jackson.databind.JsonNode;

/**
 * 插件設定。
 */
public record ErrorPageConfig(boolean enabled, String fallbackMode, String primaryColor,
                              boolean showHomeButton, boolean showDetails,
                              List<String> excludePaths, List<ErrorPageRule> rules) {

    public static final String FALLBACK_BUILTIN = "builtin";
    public static final String FALLBACK_THEME = "theme";

    static final List<String> DEFAULT_EXCLUDE_PATHS = List.of(
        "/apis/", "/api/", "/actuator/", "/console", "/uc", "/login", "/logout", "/signup",
        "/password-reset");

    public static ErrorPageConfig defaults() {
        return new ErrorPageConfig(true, FALLBACK_BUILTIN, "#4f46e5", true, false,
            DEFAULT_EXCLUDE_PATHS, List.of());
    }

    /**
     * 從 Halo ConfigMap 的群組值解析設定。
     */
    public static ErrorPageConfig from(Map<String, JsonNode> values) {
        var d = defaults();
        if (values == null) {
            return d;
        }
        var basic = values.get("basic");
        var pages = values.get("pages");

        boolean enabled = bool(basic, "enabled", d.enabled());
        String fallback = text(basic, "fallbackMode", d.fallbackMode());
        String color = text(basic, "primaryColor", d.primaryColor());
        boolean home = bool(basic, "showHomeButton", d.showHomeButton());
        boolean details = bool(basic, "showDetails", d.showDetails());
        List<String> excludes = d.excludePaths();
        if (basic != null && basic.hasNonNull("excludePaths")) {
            excludes = Arrays.stream(basic.get("excludePaths").asString("").split("\\R"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        }

        var rules = new ArrayList<ErrorPageRule>();
        if (pages != null && pages.has("rules") && pages.get("rules").isArray()) {
            for (JsonNode n : pages.get("rules")) {
                String code = text(n, "code", "").trim();
                if (code.isEmpty()) {
                    continue;
                }
                rules.add(new ErrorPageRule(code, bool(n, "enabled", true),
                    text(n, "mode", ErrorPageRule.MODE_BUILTIN), text(n, "title", ""),
                    text(n, "heading", ""), text(n, "message", ""), text(n, "html", "")));
            }
        }
        return new ErrorPageConfig(enabled, fallback, sanitizeColor(color, d.primaryColor()),
            home, details, excludes, List.copyOf(rules));
    }

    public boolean isExcluded(String path) {
        if (path == null) {
            return false;
        }
        return excludePaths.stream().anyMatch(path::startsWith);
    }

    public boolean fallbackToBuiltin() {
        return !FALLBACK_THEME.equalsIgnoreCase(fallbackMode);
    }

    /**
     * 依優先順序尋找規則：精確代碼 &gt; 範圍（4xx/5xx）&gt; default。
     */
    public Optional<ErrorPageRule> findRule(HttpStatusCode status) {
        int value = status.value();
        String exact = String.valueOf(value);
        String range = (value / 100) + "xx";
        for (String candidate : List.of(exact, range, "default")) {
            for (ErrorPageRule rule : rules) {
                if (rule.enabled() && rule.code().toLowerCase(Locale.ROOT).equals(candidate)) {
                    return Optional.of(rule);
                }
            }
        }
        return Optional.empty();
    }

    static String sanitizeColor(String color, String fallback) {
        return isValidColor(color) ? color.trim() : fallback;
    }

    public static boolean isValidColor(String color) {
        return color != null && color.matches("^#?[0-9a-zA-Z(),.%\\s]{1,40}$");
    }

    private static boolean bool(JsonNode node, String field, boolean def) {
        if (node == null || !node.hasNonNull(field)) {
            return def;
        }
        var v = node.get(field);
        if (v.isBoolean()) {
            return v.booleanValue();
        }
        return Boolean.parseBoolean(v.asString());
    }

    private static String text(JsonNode node, String field, String def) {
        if (node == null || !node.hasNonNull(field)) {
            return def;
        }
        return node.get(field).asString(def);
    }
}
