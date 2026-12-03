package io.github.dogbone0714.errorpage;

import org.springframework.stereotype.Component;
import run.halo.app.plugin.BasePlugin;
import run.halo.app.plugin.PluginContext;

/**
 * 自訂錯誤頁面插件主類別。
 */
@Component
public class ErrorPagePlugin extends BasePlugin {

    public ErrorPagePlugin(PluginContext pluginContext) {
        super(pluginContext);
    }

    @Override
    public void start() {
    }

    @Override
    public void stop() {
    }
}
