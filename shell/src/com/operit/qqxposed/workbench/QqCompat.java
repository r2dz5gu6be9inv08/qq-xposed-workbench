package com.operit.qqxposed.workbench;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.text.TextUtils;

/**
 * QQ 版本适配判定。
 *
 * 插件在 manifest 里用 qxw-target-versions 声明支持的 QQ 版本区间（语法见 VersionRule）：
 *   <meta-data android:name="qxw-target-versions" android:value="9.3.90~9.4.0, >=9.4.5" />
 * 老插件只写了 qxw-tested-target-version（单个基准版本）也认，当成一条精确规则。
 *
 * 当前 QQ 版本落在区间内 → 已验证（列表不显示提示）；对不上 / 没声明 / 读不到当前版本 → 未验证。
 */
public final class QqCompat {

    /** 新键：支持区间表达式。 */
    public static final String META_VERSIONS = "qxw-target-versions";
    /** 旧键：单个测试基准版本。 */
    public static final String META_VERSIONS_LEGACY = "qxw-tested-target-version";

    private QqCompat() {}

    /** 当前 QQ 的 versionName：运行时心跳优先，其次已安装 APK；都拿不到返回 ""。 */
    public static String currentVersion(Context c) {
        if (c == null) return "";
        try {
            RuntimeInfo.Snapshot rt = RuntimeInfo.read(c);
            if (!TextUtils.isEmpty(rt.targetVersion)) return rt.targetVersion.trim();
        } catch (Throwable ignored) {
        }
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(XposedEntry.QQ_PKG, 0);
            if (pi != null && !TextUtils.isEmpty(pi.versionName)) return pi.versionName.trim();
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** 声明区间是否涵盖给定 QQ 版本。 */
    public static boolean matches(String declared, String qqVersion) {
        return VersionRule.parse(declared).matches(qqVersion);
    }

    public static boolean verified(Context c, PluginStore.Meta m) {
        if (m == null) return false;
        return matches(m.targetVersions, currentVersion(c));
    }

    /**
     * 列表行 / 面板用的「未验证」文案：已验证返回 null（不显示任何东西）；
     * 未验证返回「未验证 ·支持 xxx」；没声明 / 读不到当前版本各有各的说法。
     */
    public static String unverifiedNote(Context c, PluginStore.Meta m) {
        if (c == null || m == null) return null;
        if (TextUtils.isEmpty(m.targetVersions)) {
            return c.getString(R.string.plugin_unverified_none);
        }
        String cur = currentVersion(c);
        if (TextUtils.isEmpty(cur)) {
            return c.getString(R.string.plugin_unverified_unknown);
        }
        if (matches(m.targetVersions, cur)) return null;
        String expr = m.targetVersions;
        if (expr.length() > 48) expr = expr.substring(0, 45) + "…";
        return c.getString(R.string.plugin_unverified_range, expr);
    }

    /** 面板里的适配行：已验证 →「适配 QQ 9.3.95」，未验证 → 未验证文案。 */
    public static String panelNote(Context c, PluginStore.Meta m) {
        if (c == null || m == null) return null;
        String note = unverifiedNote(c, m);
        if (note != null) return note;
        return c.getString(R.string.plugin_versions_ok, currentVersion(c));
    }
}