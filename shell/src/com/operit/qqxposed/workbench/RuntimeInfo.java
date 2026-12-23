package com.operit.qqxposed.workbench;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

/** Runtime heartbeat written only after the Xposed entry has actually reached the target process. */
public final class RuntimeInfo {
    private static final String PREFS = "runtime_status";
    // A 60-second heartbeat and a 3-minute freshness window tolerate brief scheduling delays.
    public static final long ACTIVE_WINDOW_MS = 3L * 60L * 1000L;

    private RuntimeInfo() {}

    static void report(Context context, Bundle data) {
        if (context == null || data == null) return;
        SharedPreferences.Editor e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        e.putLong("last_seen", System.currentTimeMillis());
        put(e, data, "target_package");
        put(e, data, "target_label");
        put(e, data, "target_version");
        put(e, data, "framework");
        put(e, data, "process");
        put(e, data, "plugin_api");
        e.putInt("engine_version", data.getInt("engine_version", -1));
        e.putInt("android_sdk", data.getInt("android_sdk", -1));
        e.putInt("pid", data.getInt("pid", -1));
        e.apply();
    }

    private static void put(SharedPreferences.Editor editor, Bundle data, String key) {
        String value = data.getString(key);
        if (value != null) editor.putString(key, value);
    }

    public static Snapshot read(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Snapshot s = new Snapshot();
        s.lastSeen = p.getLong("last_seen", 0L);
        s.targetPackage = p.getString("target_package", "com.tencent.mobileqq");
        s.targetLabel = p.getString("target_label", "QQ");
        s.targetVersion = p.getString("target_version", "");
        s.framework = p.getString("framework", "");
        s.process = p.getString("process", "");
        s.pluginApi = p.getString("plugin_api", "1");
        s.engineVersion = p.getInt("engine_version", -1);
        s.androidSdk = p.getInt("android_sdk", -1);
        s.pid = p.getInt("pid", -1);
        return s;
    }

    public static final class Snapshot {
        public long lastSeen;
        public String targetPackage = "com.tencent.mobileqq";
        public String targetLabel = "QQ";
        public String targetVersion = "";
        public String framework = "";
        public String process = "";
        public String pluginApi = "1";
        public int engineVersion = -1;
        public int androidSdk = -1;
        public int pid = -1;

        public boolean isActive() {
            long age = System.currentTimeMillis() - lastSeen;
            return lastSeen > 0L && age >= 0L && age <= ACTIVE_WINDOW_MS;
        }
    }
}
