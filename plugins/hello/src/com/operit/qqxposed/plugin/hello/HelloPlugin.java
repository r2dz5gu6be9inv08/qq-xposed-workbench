package com.operit.qqxposed.plugin.hello;

import com.operit.qqxposed.api.PluginContext;
import com.operit.qqxposed.api.QqPlugin;

/** 链路验证用最小插件：只在日志里留一行。 */
public class HelloPlugin implements QqPlugin {

    @Override
    public String id() {
        return "hello";
    }

    @Override
    public void onLoad(PluginContext ctx) {
        ctx.log("hello from " + ctx.processName() + " api=" + ctx.apiVersion());
    }
}