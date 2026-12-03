package io.github.dogbone0714.errorpage;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

class ErrorPageConfigTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private ErrorPageConfig parse(String basic, String pages) throws Exception {
        return ErrorPageConfig.from(Map.<String, JsonNode>of(
            "basic", mapper.readTree(basic), "pages", mapper.readTree(pages)));
    }

    @Test
    void ruleMatchingPrefersExactThenRangeThenDefault() throws Exception {
        var config = parse("{}", """
            {"rules":[
              {"code":"default","enabled":true,"heading":"d"},
              {"code":"4XX","enabled":true,"heading":"range"},
              {"code":"404","enabled":true,"heading":"exact"},
              {"code":"410","enabled":false,"heading":"disabled"}
            ]}""");

        assertThat(config.findRule(HttpStatus.NOT_FOUND)).get()
            .extracting(ErrorPageRule::heading).isEqualTo("exact");
        assertThat(config.findRule(HttpStatus.GONE)).get()
            .extracting(ErrorPageRule::heading).isEqualTo("range");
        assertThat(config.findRule(HttpStatus.BAD_GATEWAY)).get()
            .extracting(ErrorPageRule::heading).isEqualTo("d");
    }

    @Test
    void parsesBasicSettings() throws Exception {
        var config = parse("""
            {"enabled":false,"fallbackMode":"theme","excludePaths":"/a\\n\\n /b \\n",
             "primaryColor":"#ff0000"}""", "{}");
        assertThat(config.enabled()).isFalse();
        assertThat(config.fallbackToBuiltin()).isFalse();
        assertThat(config.excludePaths()).containsExactly("/a", "/b");
        assertThat(config.isExcluded("/b/c")).isTrue();
        assertThat(config.isExcluded("/c")).isFalse();
        assertThat(config.primaryColor()).isEqualTo("#ff0000");
    }

    @Test
    void rejectsDangerousColor() {
        assertThat(ErrorPageConfig.sanitizeColor("red;}</style><script>", "#000"))
            .isEqualTo("#000");
    }

    @Test
    void defaultsWhenNoValues() {
        var config = ErrorPageConfig.from(null);
        assertThat(config.enabled()).isTrue();
        assertThat(config.isExcluded("/apis/api.halo.run/v1alpha1/posts")).isTrue();
        assertThat(config.findRule(HttpStatusCode.valueOf(404))).isEmpty();
    }
}
