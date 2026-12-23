package com.operit.qqxposed.workbench;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 跨进程通道（壳 app 进程）。QQ 进程里的 XposedEntry 通过 ContentResolver 访问：
 *   query:  /config  -> [json]
 *           /plugin/<id> -> [id, entry, api]
 *           /plugins -> [id]
 *   openFile: /plugin/<id>/apk -> 插件 APK 二进制
 *   call:   "log" (arg=message, extras "id")
 *           "getConfig" / "setConfig" (extras: id, key, value/def)
 */
public class WorkbenchProvider extends ContentProvider {

    public static final String AUTHORITY = PluginStore.AUTHORITY;
    private static final String TAG = "QXW";

    @Override
    public boolean onCreate() {
        return true;
    }

    /** 只允许壳自己、QQ、root/shell 访问 */
    private boolean allowed() {
        int uid = android.os.Binder.getCallingUid();
        if (uid == 0 || uid == 2000 || uid == android.os.Process.myUid()) return true;
        String[] pk = getContext().getPackageManager().getPackagesForUid(uid);
        return pk != null && java.util.Arrays.asList(pk).contains("com.tencent.mobileqq");
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        if (!allowed()) return null;
        List<String> segs = uri.getPathSegments();
        if (segs == null || segs.isEmpty()) return null;
        String head = segs.get(0);
        Context c = getContext();
        if (c == null) return null;

        if ("config".equals(head)) {
            MatrixCursor mc = new MatrixCursor(new String[]{"json"});
            mc.addRow(new Object[]{PluginStore.readConfig(c)});
            return mc;
        }
        if ("plugins".equals(head)) {
            MatrixCursor mc = new MatrixCursor(new String[]{"id"});
            for (String id : PluginStore.listIds(c)) mc.addRow(new Object[]{id});
            return mc;
        }
        if ("plugin".equals(head) && segs.size() == 2) {
            String id = segs.get(1);
            MatrixCursor mc = new MatrixCursor(new String[]{"id", "entry", "api"});
            PluginStore.Meta m = PluginStore.meta(c, id);
            if (m != null) mc.addRow(new Object[]{m.id, m.entry, m.api});
            return mc;
        }
        return null;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) {
        if (!allowed()) return null;
        List<String> segs = uri.getPathSegments();
        if (segs.size() == 2 && "data".equals(segs.get(0)) && mode.contains("w")) return openData(segs.get(1));
        if (segs == null || segs.size() < 3 || !"plugin".equals(segs.get(0))) return null;
        String id = segs.get(1);
        if (!"apk".equals(segs.get(2))) return null;
        Context c = getContext();
        if (c == null) return null;
        try {
            File f = PluginStore.apkFile(c, id);
            if (!f.exists()) return null;
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (Throwable t) {
            Log.e(TAG, "openFile failed", t);
            return null;
        }
    }

    /** 大数据走文件流（Binder 单次事务上限约 1MB）；写完整了才替换正式文件 */
    private ParcelFileDescriptor openData(String key) {
        try {
            File dir = new File(getContext().getFilesDir(), "data");
            dir.mkdirs();
            String safe = key.replaceAll("[^a-zA-Z0-9_]", "_");
            final File dst = new File(dir, safe + ".json");
            final File tmp = File.createTempFile(safe, ".tmp", dir);
            return ParcelFileDescriptor.open(tmp,
                    ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_TRUNCATE,
                    new android.os.Handler(android.os.Looper.getMainLooper()),
                    new ParcelFileDescriptor.OnCloseListener() {
                        @Override public void onClose(java.io.IOException e) {
                            if (e != null || !tmp.renameTo(dst)) tmp.delete();
                        }
                    });
        } catch (Throwable t) {
            Log.e(TAG, "openData failed", t);
            return null;
        }
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context c = getContext();
        Bundle out = new Bundle();
        if (c == null) return out;
        if (c == null || !allowed()) return out;
        try {
            if ("runtimeStatus".equals(method)) {
                RuntimeInfo.report(c, extras);
                out.putBoolean("ok", true);
            } else if ("log".equals(method)) {
                String id = extras != null ? extras.getString("id", "host") : "host";
                appendLog(c, id + ": " + arg);
                out.putBoolean("ok", true);
            } else if ("getConfig".equals(method)) {
                String id = extras != null ? extras.getString("id") : null;
                String key = extras != null ? extras.getString("key") : null;
                String def = extras != null ? extras.getString("def") : null;
                Object raw = prefs(c, id).getAll().get(key);
                String v = raw == null ? def : String.valueOf(raw);
                out.putString("value", v);
            } else if ("setConfig".equals(method)) {
                String id = extras != null ? extras.getString("id") : null;
                String key = extras != null ? extras.getString("key") : null;
                String val = extras != null ? extras.getString("value") : null;
                prefs(c, id).edit().putString(key, val).apply();
                out.putBoolean("ok", true);
            }
        } catch (Throwable t) {
            Log.e(TAG, "call failed " + method, t);
        }
        return out;
    }

    private SharedPreferences prefs(Context c, String id) {
        return c.getSharedPreferences("plugin_" + (PluginStore.validId(id) ? id : "unknown"), Context.MODE_PRIVATE);
    }

    private synchronized void appendLog(Context c, String line) {
        try {
            File f = new File(c.getFilesDir(), "logs.txt");
            if (f.length() > 400 * 1024) { // 保留后半段，而不是清空
                byte[] all = PluginStore.readAll(f);
                try (FileOutputStream out = new FileOutputStream(f, false)) {
                    out.write(all, all.length / 2, all.length - all.length / 2);
                }
            }
            try (FileOutputStream out = new FileOutputStream(f, true)) {
                String ts = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                        .format(new java.util.Date());
                out.write((ts + " " + line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}