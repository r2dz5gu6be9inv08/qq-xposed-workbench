package com.operit.qqxposed.workbench;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * 文件版 SharedPreferences：把 plugin_<id> 偏好读写到 /sdcard/qqxw/prefs/<name>.json。
 * QQ 进程那边的 HostChannel 读写同一个文件（不再走 ContentProvider —— 那条路会触发 MSF ART 崩溃循环）。
 * 只实现我们实际会用到的 API；其余走默认/忽略。
 */
final class SharePrefs implements SharedPreferences {

    static final String ROOT = "/sdcard/qqxw";

    private final File file;
    private JSONObject data;
    private long loadedMtime;
    private long loadedLen = -1;

    private SharePrefs(File file) {
        this.file = file;
    }

    static SharePrefs of(Context c, String name) {
        return new SharePrefs(new File(new File(ROOT, "prefs"), name + ".json"));
    }

    /**
     * 每次都直接读盘：文件只有几百字节，但 last_seen 这种值每秒都在变而文件长度不变，
     * 靠 mtime 缓存会（秒级精度下）把旧值当新值 → 界面误判「未激活」/ 数字不涨。
     */
    private synchronized void reload(boolean force) {
        try {
            if (!file.exists()) {
                data = new JSONObject();
                loadedMtime = 0;
                loadedLen = 0;
                return;
            }
            String s = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            data = s.isEmpty() ? new JSONObject() : new JSONObject(s);
            loadedMtime = file.lastModified();
            loadedLen = file.length();
        } catch (Throwable t) {
            if (data == null) data = new JSONObject();
        }
    }

    private synchronized JSONObject obj() {
        reload(false);
        return data;
    }

    @Override public synchronized Map<String, ?> getAll() {
        JSONObject o = obj();
        Map<String, Object> out = new HashMap<String, Object>();
        for (Iterator<String> it = o.keys(); it.hasNext(); ) {
            String k = it.next();
            Object v = o.opt(k);
            out.put(k, v == null ? null : String.valueOf(v));
        }
        return out;
    }

    @Override public synchronized String getString(String key, String def) {
        JSONObject o = obj();
        if (!o.has(key)) return def;
        Object v = o.opt(key);
        if (v == null || v == JSONObject.NULL) return def;
        return String.valueOf(v);
    }

    @Override public Set<String> getStringSet(String key, Set<String> def) {
        return def;
    }

    @Override public synchronized int getInt(String key, int def) {
        String s = getString(key, null);
        if (s == null) return def;
        try { return Integer.parseInt(s); } catch (Throwable t) { return def; }
    }

    @Override public synchronized long getLong(String key, long def) {
        String s = getString(key, null);
        if (s == null) return def;
        try { return Long.parseLong(s); } catch (Throwable t) { return def; }
    }

    @Override public synchronized float getFloat(String key, float def) {
        String s = getString(key, null);
        if (s == null) return def;
        try { return Float.parseFloat(s); } catch (Throwable t) { return def; }
    }

    @Override public synchronized boolean getBoolean(String key, boolean def) {
        String s = getString(key, null);
        if (s == null) return def;
        return "true".equals(s);
    }

    @Override public synchronized boolean contains(String key) {
        return obj().has(key);
    }

    @Override public Editor edit() {
        return new Editor() {
            private final Map<String, String> puts = new HashMap<String, String>();
            private boolean cleared;

            @Override public Editor putString(String k, String v) { puts.put(k, v); return this; }
            @Override public Editor putStringSet(String k, Set<String> v) { return this; }
            @Override public Editor putInt(String k, int v) { puts.put(k, String.valueOf(v)); return this; }
            @Override public Editor putLong(String k, long v) { puts.put(k, String.valueOf(v)); return this; }
            @Override public Editor putFloat(String k, float v) { puts.put(k, String.valueOf(v)); return this; }
            @Override public Editor putBoolean(String k, boolean v) { puts.put(k, v ? "true" : "false"); return this; }
            @Override public Editor remove(String k) { puts.put(k, null); return this; }
            @Override public Editor clear() { cleared = true; return this; }
            @Override public boolean commit() { flush(); return true; }
            @Override public void apply() { flush(); }

            private void flush() {
                synchronized (SharePrefs.this) {
                    reload(true);   // 先读盘上最新（QQ 进程可能刚写了 _queue/_progress），再合并本次修改
                    try {
                        if (cleared) data = new JSONObject();
                        for (Map.Entry<String, String> e : puts.entrySet()) {
                            if (e.getValue() == null) data.remove(e.getKey());
                            else data.put(e.getKey(), e.getValue());
                        }
                    } catch (Throwable ignored) {
                    }
                    try {
                        File dir = file.getParentFile();
                        if (dir != null && !dir.exists()) dir.mkdirs();
                        File tmp = new File(dir, file.getName() + ".tmp." + android.os.Process.myPid());
                        try (FileOutputStream out = new FileOutputStream(tmp)) {
                            out.write(data.toString().getBytes(StandardCharsets.UTF_8));
                        }
                        tmp.renameTo(file);
                        loadedMtime = file.lastModified();
                        loadedLen = file.length();
                    } catch (Throwable ignored) {
                    }
                }
            }
        };
    }

    @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
    @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
}