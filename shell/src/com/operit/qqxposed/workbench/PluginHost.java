package com.operit.qqxposed.workbench;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** 单进程内只跑一次：读配置 → 加载插件。 */
final class PluginHost {

    private static final String TAG = XposedEntry.TAG;
    private static boolean started = false;
    private static final Handler HEARTBEAT_HANDLER = new Handler(Looper.getMainLooper());
    private static Runnable heartbeat;

    private PluginHost() {}

    static synchronized void start(final Context ctx, final XC_LoadPackage.LoadPackageParam lp,
                                   final String framework, final int engineVersion) {
        if (started) return;
        started = true;
        Log.i(TAG, "PluginHost.start framework=" + framework + " proc=" + lp.processName);
        reportRuntime(ctx, lp, framework, engineVersion);
        heartbeat = new Runnable() {
            @Override public void run() {
                reportRuntime(ctx, lp, framework, engineVersion);
                HEARTBEAT_HANDLER.postDelayed(this, 60L * 1000L);
            }
        };
        HEARTBEAT_HANDLER.postDelayed(heartbeat, 60L * 1000L);
        try {
            new PluginLoader(ctx, lp).loadAll();
        } catch (Throwable t) {
            Log.e(TAG, "PluginHost fatal", t);
            HostChannel.log(ctx, "host", "PluginHost fatal: " + t);
        }
    }

    private static void reportRuntime(Context ctx, XC_LoadPackage.LoadPackageParam lp,
                                      String framework, int engineVersion) {
        HostChannel.reportRuntime(ctx, lp, framework, engineVersion);
    }
}