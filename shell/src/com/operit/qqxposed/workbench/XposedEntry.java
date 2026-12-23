package com.operit.qqxposed.workbench;

import android.app.Application;
import android.content.Context;
import android.util.Log;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Legacy Xposed 入口；支持实现传统 Xposed API 的框架。 */
public class XposedEntry implements IXposedHookLoadPackage {

    public static final String TAG = "QXW";
    public static final String QQ_PKG = "com.tencent.mobileqq";
    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!QQ_PKG.equals(lpparam.packageName)) return;
        // 只在 QQ 主进程加载模块：MSF 等子进程里注入/hook 会触发 ART 崩溃（ShouldUseInterpreterEntrypoint
        // SIGSEGV，MSF 每 5~8 秒重启一次 → 弱网/发消息延迟）。插件（onMsfPush 等）都在主进程工作，无需子进程。
        if (!QQ_PKG.equals(lpparam.processName)) {
            Log.i(TAG, "skip non-main process: " + lpparam.processName);
            return;
        }


        final String framework = FrameworkDetector.detect();
        final int engineVersion = FrameworkDetector.engineVersion();
        XposedBridge.log("[QXW] entry loaded framework=" + framework + " proc=" + lpparam.processName);
        Log.i(TAG, "entry loaded framework=" + framework + " proc=" + lpparam.processName
                + " engine=" + engineVersion + " sdk=" + android.os.Build.VERSION.SDK_INT);

        // Only a successful injection into the actual QQ process can report an active runtime.
        XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Context ctx = (Context) param.thisObject;
                if (ctx != null) PluginHost.start(ctx, lpparam, framework, engineVersion);
            }
        });
    }
}