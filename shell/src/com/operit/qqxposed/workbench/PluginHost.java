package com.operit.qqxposed.workbench;

import android.content.Context;
import android.util.Log;

import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** 单进程内只跑一次：读配置 → 加载插件。 */
final class PluginHost {

    private static final String TAG = XposedEntry.TAG;
    private static boolean started = false;

    private PluginHost() {}

    static synchronized void start(final Context ctx, final XC_LoadPackage.LoadPackageParam lp,
                                   final String framework, final int engineVersion) {
        if (started) return;
        started = true;
        if (new java.io.File("/sdcard/qqxw/.no_host").exists()) {
            Log.i(TAG, "no_host flag set: skip PluginHost");
            return;
        }
        Log.i(TAG, "PluginHost.start framework=" + framework + " proc=" + lp.processName);
        // 心跳（运行时激活状态）：独立线程 + 1.5s 间隔。
        // 原来挂在 QQ 主线程、400ms 一次，每次都是一次跨进程 ContentResolver.call——
        // 高频 IPC 把 QQ 主线程搅坏，是 :MSF ART 崩溃循环（弱网）的诱因之一（见 XposedEntry 注释）。
        Thread hb = new Thread(new Runnable() {
            @Override public void run() {
                for (;;) {
                    try { reportRuntime(ctx, lp, framework, engineVersion); } catch (Throwable ignored) {}
                    try {
                        Thread.sleep(RuntimeInfo.HEARTBEAT_MS);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "qxw-heartbeat");
        hb.setDaemon(true);
        hb.start();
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