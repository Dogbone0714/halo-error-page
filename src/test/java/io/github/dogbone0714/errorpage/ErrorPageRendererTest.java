package io.github.dogbone0714.errorpage;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ErrorPageRendererTest {

    private final ErrorPageConfig config = ErrorPageConfig.defaults();

    @Test
    void builtinTemplateUsesDefaultMessagesAndEscapesPath() {
        String html = ErrorPageRenderer.build(config, null, HttpStatus.NOT_FOUND,
            "/<script>alert(1)</script>", "我的部落格", "req-1", null);
        assertThat(html)
            .contains("404", "找不到這個頁面", "我的部落格", "返回首頁")
            .contains("&lt;script&gt;")
            .doesNotContain("<script>alert(1)</script>")
            .doesNotContain("{{");
    }

    @Test
    void customHtmlRuleIsRenderedWithPlaceholders() {
        var rule = new ErrorPageRule("503", true, "html", "", "維護中", "", 
            "<h1>{{heading}}</h1><p>{{status}} {{path}} {{unknown}}</p>");
        String html = ErrorPageRenderer.build(config, rule, HttpStatus.SERVICE_UNAVAILABLE,
            "/x", "site", "id", null);
        assertThat(html).isEqualTo("<h1>維護中</h1><p>503 /x {{unknown}}</p>");
    }

    @Test
    void detailsOnlyShownWhenEnabled() {
        var ex = new IllegalStateException("boom");
        assertThat(ErrorPageRenderer.build(config, null, HttpStatus.INTERNAL_SERVER_ERROR, "/",
            "", "id", ex)).doesNotContain("boom");
        var verbose = new ErrorPageConfig(true, "builtin", "#000", false, true, List.of(),
            List.of());
        assertThat(ErrorPageRenderer.build(verbose, null, HttpStatus.INTERNAL_SERVER_ERROR, "/",
            "", "id", ex)).contains("boom").doesNotContain("返回首頁");
    }
}
