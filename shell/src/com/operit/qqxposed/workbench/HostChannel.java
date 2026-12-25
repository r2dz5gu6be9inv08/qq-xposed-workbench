package com.operit.qqxposed.workbench;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;

import de.robv.android.xposed.callbacks.XC_LoadPackage;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * QQ 进程侧 ↔ 工作台 App 的通道 —— 走 /sdcard/qqxw 下的文件。
 *
 * 以前用 ContentResolver 调壳的 WorkbenchProvider。实测（2026-12-24 早）：
 * 只要从 QQ 进程发一次那样的 IPC（哪怕只是一次 query 读 config），
 * QQ 的 :MSF 进程就开始每 ~10 秒 ART 崩溃一次（ShouldUseInterpreterEntrypoint）→ 弱网。
 * 文件通道不经过 ContentResolver，绕开那个触发点。（QQ 有 READ/WRITE_EXTERNAL_STORAGE，Android 10 可写 /sdcard）
 *
 * 目录约定（壳侧写 config/plugins/prefs，QQ 侧写 prefs/data/log）：
 *   /sdcard/qqxw/config.json                  enabled 列表（壳写，QQ 读）
 *   /sdcard/qqxw/plugins/<id>.apk             插件 APK（壳同步，QQ 读）
 *   /sdcard/qqxw/prefs/plugin_<id>.json       键值偏好（UI 配置 + 命令 _act_* + QQ 状态 _queue/_progress）
 *   /sdcard/qqxw/prefs/runtime_status.json    心跳
 *   /sdcard/qqxw/data/<key>.json              putData
 *   /sdcard/qqxw/log.txt                      追加日志
 */
final class HostChannel {

    static final String ROOT = "/sdcard/qqxw";
    private static final Object LOCK = new Object();

    private HostChannel() {}

    static File file(String... parts) {
        File cur = new File(ROOT);
        for (String p : parts) cur = new File(cur, p);
        return cur;
    }

    static String readText(File f) {
        try {
            if (!f.exists()) return null;
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    static void writeText(File f, String text) {
        try {
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            File tmp = new File(dir, f.getName() + ".tmp." + android.os.Process.myPid());
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ config / 插件

    /** /config -> json 字符串；失败返回 null */
    static String readConfig(Context c) {
        return readText(file("config.json"));
    }

    static final class Meta {
        String id, entry, api;
    }

    static Meta readMeta(Context c, String id) {
        try {
            File apk = file("plugins", id + ".apk");
            if (!apk.exists()) return null;
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_META_DATA);
            if (pi == null || pi.applicationInfo == null) return null;
            Bundle md = pi.applicationInfo.metaData;
            if (md == null) return null;
            if (!"true".equals(String.valueOf(md.get("qxw-plugin")))) return null;
            Meta m = new Meta();
            Object idv = md.get("qxw-plugin-id");
            Object en = md.get("qxw-entry");
            Object api = md.get("qxw-api-version");
            m.id = idv == null ? null : String.valueOf(idv);
            m.entry = en == null ? null : String.valueOf(en);
            m.api = api == null ? null : String.valueOf(api);
            if (m.entry == null || m.entry.isEmpty()) return null;
            return m;
        } catch (Throwable t) {
            return null;
        }
    }

    static InputStream openApk(Context c, String id) {
        try {
            File apk = file("plugins", id + ".apk");
            if (!apk.exists()) return null;
            return new FileInputStream(apk);
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------ prefs

    private static File prefsFile(String id) {
        return file("prefs", "plugin_" + id + ".json");
    }

    private static JSONObject readJson(File f) {
        String s = readText(f);
        if (s == null || s.isEmpty()) return new JSONObject();
        try {
            return new JSONObject(s);
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    static String getConfig(Context c, String id, String key, String def) {
        synchronized (LOCK) {
            JSONObject o = readJson(prefsFile(id));
            if (!o.has(key)) return def;
            Object v = o.opt(key);
            if (v == null || v == JSONObject.NULL) return def;
            return String.valueOf(v);
        }
    }

    static void setConfig(Context c, String id, String key, String value) {
        synchronized (LOCK) {
            File f = prefsFile(id);
            JSONObject o = readJson(f);
            try {
                o.put(key, value);
            } catch (Throwable ignored) {
            }
            writeText(f, o.toString());
        }
    }

    static void putData(Context c, String key, String value) {
        writeText(file("data", sanitize(key) + ".json"), value);
    }

    private static String sanitize(String key) {
        if (key == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < key.length(); i++) {
            char ch = key.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9') || ch == '_' || ch == '-') sb.append(ch);
            else sb.append('_');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ runtime / log

    static void reportRuntime(Context c, XC_LoadPackage.LoadPackageParam lp,
                              String framework, int engineVersion) {
        try {
            JSONObject o = new JSONObject();
            String packageName = lp.packageName;
            String label = "QQ";
            String version = "";
            try {
                PackageManager pm = c.getPackageManager();
                PackageInfo pi = pm.getPackageInfo(packageName, 0);
                version = pi.versionName == null ? "" : pi.versionName;
                if (pi.applicationInfo != null) {
                    label = String.valueOf(pm.getApplicationLabel(pi.applicationInfo));
                }
            } catch (Throwable ignored) {
            }
            o.put("last_seen", System.currentTimeMillis());
            o.put("target_package", packageName);
            o.put("target_label", label);
            o.put("target_version", version);
            o.put("framework", framework == null ? "Xposed API 兼容框架（具体实现未识别）" : framework);
            o.put("process", lp.processName == null ? packageName : lp.processName);
            o.put("plugin_api", com.operit.qqxposed.api.Api.VERSION);
            o.put("engine_version", engineVersion);
            o.put("android_sdk", android.os.Build.VERSION.SDK_INT);
            o.put("pid", android.os.Process.myPid());
            writeText(file("prefs", "runtime_status.json"), o.toString());
        } catch (Throwable t) {
            android.util.Log.w(XposedEntry.TAG, "runtime status report failed", t);
        }
    }

    static void log(Context c, String id, String msg) {
        synchronized (LOCK) {
            try {
                File f = file("log.txt");
                File dir = f.getParentFile();
                if (dir != null && !dir.exists()) dir.mkdirs();
                if (f.exists() && f.length() > 512 * 1024) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
                String line = System.currentTimeMillis() + " " + id + " " + msg + "\n";
                try (FileOutputStream out = new FileOutputStream(f, true)) {
                    out.write(line.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Throwable ignored) {
            }
        }
    }
}