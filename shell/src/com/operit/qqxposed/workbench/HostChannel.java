package com.operit.qqxposed.workbench;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.io.InputStream;

/** QQ 进程侧对 WorkbenchProvider 的薄封装（ContentResolver 调用）。 */
final class HostChannel {

    private HostChannel() {}

    private static Uri u(String path) {
        return Uri.parse(PluginStore.BASE_URI + path);
    }

    /** /config -> json 字符串；失败返回 null */
    static String readConfig(Context c) {
        try (Cursor cur = c.getContentResolver().query(u("/config"), null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Throwable ignored) {
        }
        return null;
    }

    static final class Meta {
        String id, entry, api;
    }

    static Meta readMeta(Context c, String id) {
        try (Cursor cur = c.getContentResolver().query(u("/plugin/" + id), null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                Meta m = new Meta();
                m.id = cur.getString(0);
                m.entry = cur.getString(1);
                m.api = cur.getString(2);
                return m;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static InputStream openApk(Context c, String id) {
        try {
            return c.getContentResolver().openInputStream(u("/plugin/" + id + "/apk"));
        } catch (Throwable t) {
            return null;
        }
    }


    static void reportRuntime(Context c, XC_LoadPackage.LoadPackageParam lp,
                              String framework, int engineVersion) {
        try {
            android.os.Bundle b = new android.os.Bundle();
            String packageName = lp.packageName;
            String label = "QQ";
            String version = "";
            try {
                android.content.pm.PackageManager pm = c.getPackageManager();
                android.content.pm.PackageInfo pi = pm.getPackageInfo(packageName, 0);
                version = pi.versionName == null ? "" : pi.versionName;
                if (pi.applicationInfo != null) label = String.valueOf(pm.getApplicationLabel(pi.applicationInfo));
            } catch (Throwable ignored) {
            }
            b.putString("target_package", packageName);
            b.putString("target_label", label);
            b.putString("target_version", version);
            b.putString("framework", framework == null ? "Xposed API 兼容框架（具体实现未识别）" : framework);
            b.putString("process", lp.processName == null ? packageName : lp.processName);
            b.putString("plugin_api", com.operit.qqxposed.api.Api.VERSION);
            b.putInt("engine_version", engineVersion);
            b.putInt("android_sdk", android.os.Build.VERSION.SDK_INT);
            b.putInt("pid", android.os.Process.myPid());
            c.getContentResolver().call(u(""), "runtimeStatus", null, b);
        } catch (Throwable t) {
            android.util.Log.w(XposedEntry.TAG, "runtime status report failed", t);
        }
    }

    static void log(Context c, String id, String msg) {
        try {
            Bundle b = new Bundle();
            b.putString("id", id);
            c.getContentResolver().call(u(""), "log", msg, b);
        } catch (Throwable ignored) {
        }
    }

    static String getConfig(Context c, String id, String key, String def) {
        try {
            Bundle b = new Bundle();
            b.putString("id", id);
            b.putString("key", key);
            b.putString("def", def);
            Bundle r = c.getContentResolver().call(u(""), "getConfig", null, b);
            if (r != null) return r.getString("value", def);
        } catch (Throwable ignored) {
        }
        return def;
    }

    static void putData(Context c, String key, String value) {
        try (java.io.OutputStream out = c.getContentResolver()
                .openOutputStream(u("/data/" + Uri.encode(key)), "wt")) {
            out.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable t) {
            android.util.Log.w(XposedEntry.TAG, "putData failed " + key, t);
        }
    }

    static void setConfig(Context c, String id, String key, String value) {
        try {
            Bundle b = new Bundle();
            b.putString("id", id);
            b.putString("key", key);
            b.putString("value", value);
            c.getContentResolver().call(u(""), "setConfig", null, b);
        } catch (Throwable ignored) {
        }
    }
}