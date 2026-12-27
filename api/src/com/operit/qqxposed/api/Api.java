package com.operit.qqxposed.api;

/** 插件 API 常量。 */
public final class Api {
    private Api() {}

    /**
     * 当前壳提供的 API 版本。只增不删：
     * v2 加入统一 hook 契约（HookParam/Hook）；
     * v3 加入面板 checklist 控件；
     * v4 加入声明式 collection 集合原语（indexKey/dataPrefix/commands/detail）与自适应轮询。
     */
    public static final String VERSION = "4";

    /**
     * 插件声明的 api 版本是否被当前壳兼容。
     * 规则：插件要求的版本 &lt;= 壳版本 且 &gt;= 1；为空按 1 处理（老插件）。
     */
    public static boolean compatible(String required) {
        int need = 1;
        try {
            if (required != null && !required.trim().isEmpty()) need = Integer.parseInt(required.trim());
        } catch (Throwable ignored) {
            return false;
        }
        int have;
        try {
            have = Integer.parseInt(VERSION);
        } catch (Throwable t) {
            have = 0;
        }
        return need >= 1 && need <= have;
    }

    /** manifest meta-data 名称 */
    public static final String META_PLUGIN = "qxw-plugin";
    public static final String META_ID = "qxw-plugin-id";
    public static final String META_ENTRY = "qxw-entry";
    public static final String META_API_VERSION = "qxw-api-version";
    public static final String META_TARGET_VERSIONS = "qxw-target-versions";
    public static final String META_TESTED_TARGET_VERSION = "qxw-tested-target-version";
}
