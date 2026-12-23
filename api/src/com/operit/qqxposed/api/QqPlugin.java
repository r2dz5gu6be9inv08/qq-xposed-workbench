package com.operit.qqxposed.api;

/**
 * 插件契约。apiVersion = {@link Api#VERSION}。
 * 实现类由插件 APK 提供，经 DexClassLoader 加载（父 classloader = 壳）。
 */
public interface QqPlugin {

    /** 与 plugin manifest meta-data qxw-plugin-id 一致 */
    String id();

    /** 在 QQ 进程内被调用；在此安装 hook。异常会被壳捕获并记录。 */
    void onLoad(PluginContext ctx) throws Throwable;

    /** 卸载（当前实现为空操作，保留） */
    default void onUnload() {}
}
