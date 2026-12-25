package io.github.dogbone0714.errorpage.mcp;

import io.github.dogbone0714.errorpage.ErrorPageRenderer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import run.halo.app.extension.ReactiveExtensionClient;

/**
 * 只有在安裝並啟用官方 MCP Server 插件時才註冊 MCP 工具。
 *
 * <p>條件必須寫成字串類別名稱：沒有 MCP Server 時，執行環境中不存在該 API 類別。</p>
 */
@Configuration
@ConditionalOnClass(name = "run.halo.mcpserver.api.McpToolProvider")
public class McpToolConfiguration {

    @Bean
    ErrorPageMcpToolProvider errorPageMcpToolProvider(ErrorPageRenderer renderer,
        ReactiveExtensionClient client) {
        return new ErrorPageMcpToolProvider(renderer, client);
    }
}
