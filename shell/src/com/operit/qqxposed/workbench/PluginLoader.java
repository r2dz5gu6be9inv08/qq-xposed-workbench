package com.operit.qqxposed.workbench;

import android.content.Context;
import android.util.Log;

import com.operit.qqxposed.api.Api;
import com.operit.qqxposed.api.QqPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

import dalvik.system.DexClassLoader;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** QQ 进程内：按 config.enabled 列表挨个加载插件。 */
final class PluginLoader {

    private static final String TAG = XposedEntry.TAG;

    private final Context ctx;
    private final XC_LoadPackage.LoadPackageParam lp;

    PluginLoader(Context ctx, XC_LoadPackage.LoadPackageParam lp) {
        this.ctx = ctx;
        this.lp = lp;
    }

    void loadAll() {
        String js = HostChannel.readConfig(ctx);
        if (js == null) {
            Log.w(TAG, "config unreadable (provider unreachable?)");
            return;
        }
        JSONArray enabled;
        try {
            enabled = new JSONObject(js).optJSONArray("enabled");
        } catch (Throwable t) {
            Log.w(TAG, "bad config json: " + js);
            return;
        }
        if (enabled == null || enabled.length() == 0) {
            Log.i(TAG, "no enabled plugins");
            return;
        }
        int ok = 0, fail = 0;
        for (int i = 0; i < enabled.length(); i++) {
            String id = enabled.optString(i, null);
            if (id == null || id.trim().isEmpty()) continue;
            try {
                load(id);
                ok++;
            } catch (Throwable t) {
                fail++;
                Log.e(TAG, "plugin " + id + " load failed", t);
                HostChannel.log(ctx, id, "load failed: " + t);
            }
        }
        HostChannel.log(ctx, "host", "loaded ok=" + ok + " fail=" + fail
                + " proc=" + lp.processName);
    }

    private void load(String id) throws Throwable {
        HostChannel.Meta m = HostChannel.readMeta(ctx, id);
        if (m == null) throw new IllegalStateException("no meta (or not a qxw plugin)");
        if (!Api.compatible(m.api)) {
            throw new IllegalStateException("plugin requires api " + m.api + ", workbench provides " + Api.VERSION);
        }

        File dir = new File(ctx.getCacheDir(), "qqxw");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File apk = new File(dir, id + ".apk");

        try (InputStream in = HostChannel.openApk(ctx, id)) {
            if (in == null) throw new IllegalStateException("apk stream null");
            // QQ 多进程同时启动，临时文件按 pid 区分
            File tmp = new File(dir, id + ".apk." + android.os.Process.myPid());
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            //noinspection ResultOfMethodCallIgnored
            if (!tmp.renameTo(apk)) throw new IllegalStateException("apk rename failed");
        }
        // 按「大小+修改时间」签名判断插件是否换过——只比大小会漏掉等长更新，导致旧 odex 被复用
        File stamp = new File(dir, id + ".stamp");
        String sig = apk.length() + ":" + apk.lastModified();
        String oldSig = "";
        try {
            if (stamp.exists()) oldSig = new String(java.nio.file.Files.readAllBytes(stamp.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (Throwable ignored) {
        }
        if (!sig.equals(oldSig)) {
            deleteRec(new File(dir, "odex"), id);
            try {
                java.nio.file.Files.write(stamp.toPath(), sig.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
            }
        }
        File odex = new File(new File(dir, "odex"), id);
        //noinspection ResultOfMethodCallIgnored
        odex.mkdirs();

        DexClassLoader cl = new DexClassLoader(apk.getAbsolutePath(), odex.getAbsolutePath(),
                null, PluginLoader.class.getClassLoader());
        Class<?> cls = Class.forName(m.entry, true, cl);
        Object inst = cls.getDeclaredConstructor().newInstance();
        if (!(inst instanceof QqPlugin)) throw new IllegalStateException("not a QqPlugin: " + m.entry);

        ((QqPlugin) inst).onLoad(new PluginContextImpl(ctx, id, lp));
        Log.i(TAG, "plugin loaded: " + id + " (" + m.entry + ") proc=" + lp.processName);
        HostChannel.log(ctx, id, "loaded in " + lp.processName);
    }

    private static void deleteRec(File target, String id) {
        // 只删 id 相关缓存目录，避免误删别插件
        File f = target;
        if (f.exists() && id != null) {
            File sub = new File(f, id);
            deleteRec2(sub);
        }
    }

    private static void deleteRec2(File f) {
        if (f == null || !f.exists()) return;
        File[] cs = f.listFiles();
        if (cs != null) for (File c : cs) deleteRec2(c);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}