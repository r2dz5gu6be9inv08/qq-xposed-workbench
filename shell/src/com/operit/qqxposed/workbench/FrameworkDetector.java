package com.operit.qqxposed.workbench;

import de.robv.android.xposed.XposedBridge;

/** Best-effort framework identification from the injected process. */
final class FrameworkDetector {
    private FrameworkDetector() {}

    static String detect() {
        ClassLoader[] loaders = new ClassLoader[] {
                FrameworkDetector.class.getClassLoader(),
                Thread.currentThread().getContextClassLoader(),
                ClassLoader.getSystemClassLoader()
        };

        // Vector keeps a classic Xposed compatibility layer and has stable implementation classes.
        if (hasAny(loaders,
                "org.matrix.vector.Startup",
                "org.matrix.vector.core.Main",
                "org.matrix.vector.impl.core.VectorServiceClient")) {
            return "Vector";
        }

        // LSPosed implementation markers. A fork that changes these names falls back safely.
        if (hasAny(loaders,
                "org.lsposed.lspd.core.Main",
                "org.lsposed.lspd.core.Startup",
                "org.lsposed.lspd.impl.LSPosedContext",
                "org.lsposed.lspd.nativebridge.HookBridge",
                "org.lsposed.lspd.hooker.AttachHooker")) {
            return "LSPosed / LSPosed 衍生框架";
        }

        if (hasAny(loaders,
                "com.elderdrivers.riru.edxp.IXposedHookZygoteInit",
                "com.elderdrivers.riru.edxp.proxy.XposedBridge")) {
            return "EdXposed";
        }

        if (hasAny(loaders,
                "com.swift.sandhook.xposedcompat.XposedCompat",
                "com.swift.sandhook.xposedcompat.methodgen.HookMaker")) {
            return "SandHook Xposed 兼容框架";
        }

        String source = xposedBridgeSource() + " " + classLoaderHints();
        String lower = source.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("vector") || lower.contains("matrix")) return "Vector / Vector 衍生框架";
        if (lower.contains("lsposed") || lower.contains("lspd")) return "LSPosed / LSPosed 衍生框架";
        if (lower.contains("edxposed")) return "EdXposed";
        if (lower.contains("lspatch")) return "LSPatch（Legacy Xposed 兼容）";
        if (lower.contains("taichi") || lower.contains("exposed")) return "TaiChi / Exposed 兼容框架";

        return "Xposed API 兼容框架（具体实现未识别）";
    }

    private static boolean hasAny(ClassLoader[] loaders, String... names) {
        for (String name : names) {
            for (ClassLoader loader : loaders) {
                if (loader == null) continue;
                try {
                    Class.forName(name, false, loader);
                    return true;
                } catch (Throwable ignored) {
                }
            }
        }
        return false;
    }

    private static String classLoaderHints() {
        StringBuilder out = new StringBuilder();
        ClassLoader loader = FrameworkDetector.class.getClassLoader();
        int depth = 0;
        while (loader != null && depth++ < 8) {
            try {
                out.append(loader.getClass().getName()).append(' ')
                        .append(String.valueOf(loader)).append(' ');
            } catch (Throwable ignored) {
            }
            loader = loader.getParent();
        }
        return out.toString();
    }

    private static String xposedBridgeSource() {
        try {
            java.security.ProtectionDomain pd = XposedBridge.class.getProtectionDomain();
            if (pd != null && pd.getCodeSource() != null && pd.getCodeSource().getLocation() != null) {
                return String.valueOf(pd.getCodeSource().getLocation());
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** 把 detect()/runtime_status.json 里的框架串（可能含中文）按当前语言输出。 */
    static String localize(android.content.Context c, String raw) {
        return c.getString(kindOf(raw));
    }

    /** 短名（用于首页状态卡 pill，如 "Vector · QQ 9.3.95"）；未知返回 ""。 */
    static String shortName(String raw) {
        switch (kind(raw)) {
            case "vector": return "Vector";
            case "lsposed": return "LSPosed";
            case "edxposed": return "EdXposed";
            case "lspatch": return "LSPatch";
            case "taichi": return "TaiChi";
            case "sandhook": return "SandHook";
            default: return "";
        }
    }

    private static int kindOf(String raw) {
        switch (kind(raw)) {
            case "vector": return R.string.fw_vector;
            case "lsposed": return R.string.fw_lsposed;
            case "edxposed": return R.string.fw_edxposed;
            case "lspatch": return R.string.fw_lspatch;
            case "taichi": return R.string.fw_taichi;
            case "sandhook": return R.string.fw_sandhook;
            default: return R.string.fw_unknown;
        }
    }

    private static String kind(String raw) {
        String l = raw == null ? "" : raw.toLowerCase(java.util.Locale.ROOT);
        if (l.contains("vector") || l.contains("matrix")) return "vector";
        if (l.contains("lsposed") || l.contains("lspd")) return "lsposed";
        if (l.contains("edxposed")) return "edxposed";
        if (l.contains("lspatch")) return "lspatch";
        if (l.contains("taichi") || l.contains("exposed")) return "taichi";
        if (l.contains("sandhook")) return "sandhook";
        return "unknown";
    }

    static int engineVersion() {
        try {
            Object value = XposedBridge.class.getMethod("getXposedVersion").invoke(null);
            if (value instanceof Number) return ((Number) value).intValue();
        } catch (Throwable ignored) {
        }
        return -1;
    }
}
