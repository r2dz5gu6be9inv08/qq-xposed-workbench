package com.operit.qqxposed.workbench;

import android.content.Context;
import android.util.Log;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Legacy Xposed 入口；支持实现传统 Xposed API 的框架。
 *
 * 只在 QQ 主进程干活（MSF 等子进程直接 return）。
 * 不要在这里 hook android.app.Application#attach：那是框架类，LSPosed/Vector 会把它当成
 * 全 app 的方法去 deopt（所有进程共享同一份 oat），结果 QQ 的 :MSF 进程每 ~10 秒
 * ART ShouldUseInterpreterEntrypoint SIGSEGV 重启一次 → 弱网（2026-12-23 17:02 起、以及 12-24 早上复发）。
 * 拿 Application 的方式改成：后台线程反射 ActivityThread 轮询 currentActivityThread().getApplication()。
 */
public class XposedEntry implements IXposedHookLoadPackage {

    public static final String TAG = "QXW";
    public static final String QQ_PKG = "com.tencent.mobileqq";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!QQ_PKG.equals(lpparam.packageName)) return;
        if (!QQ_PKG.equals(lpparam.processName)) {
            Log.i(TAG, "skip non-main process: " + lpparam.processName);
            return;
        }

        final String framework = FrameworkDetector.detect();
        final int engineVersion = FrameworkDetector.engineVersion();
        Log.i(TAG, "entry loaded framework=" + framework + " proc=" + lpparam.processName
                + " engine=" + engineVersion + " sdk=" + android.os.Build.VERSION.SDK_INT);

        final XC_LoadPackage.LoadPackageParam lp = lpparam;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                Context app = waitForApplication();
                if (app == null) {
                    Log.e(TAG, "application never became available; plugin host not started");
                    return;
                }
                try {
                    PluginHost.start(app, lp, framework, engineVersion);
                } catch (Throwable e) {
                    Log.e(TAG, "PluginHost.start failed", e);
                }
            }
        }, "qxw-wait-app");
        t.setDaemon(true);
        t.start();
    }

    /** ActivityThread.currentActivityThread().getApplication()；早期可能为 null，轮询等它。 */
    private static Context waitForApplication() {
        for (int i = 0; i < 600; i++) {   // 最长 2 分钟
            try {
                Class<?> at = Class.forName("android.app.ActivityThread");
                Object thread = at.getMethod("currentActivityThread").invoke(null);
                if (thread != null) {
                    Object app = at.getMethod("getApplication").invoke(thread);
                    if (app instanceof Context) return (Context) app;
                }
            } catch (Throwable ignored) {
            }
            try {
                Thread.sleep(200L);
            } catch (InterruptedException e) {
                return null;
            }
        }
        return null;
    }
}