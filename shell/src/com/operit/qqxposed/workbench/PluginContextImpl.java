package com.operit.qqxposed.workbench;

import android.app.Application;
import android.content.Context;
import android.util.Log;

import com.operit.qqxposed.api.Api;
import com.operit.qqxposed.api.PluginContext;

import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** PluginContext 实现：QQ 进程内。 */
final class PluginContextImpl implements PluginContext {

    private final Context app;
    private final Application application;
    private final String id;
    private final XC_LoadPackage.LoadPackageParam lp;

    PluginContextImpl(Context app, String id, XC_LoadPackage.LoadPackageParam lp) {
        this.app = app;
        this.id = id;
        this.lp = lp;
        Application a = null;
        try {
            if (app instanceof Application) {
                a = (Application) app;
            } else if (app != null) {
                Context ac = app.getApplicationContext();
                if (ac instanceof Application) a = (Application) ac;
            }
        } catch (Throwable ignored) {
        }
        if (a == null) {
            try {
                Class<?> at = Class.forName("android.app.ActivityThread");
                Object cur = at.getMethod("currentApplication").invoke(null);
                if (cur instanceof Application) a = (Application) cur;
            } catch (Throwable ignored) {
            }
        }
        this.application = a;
    }

    @Override public String pluginId() { return id; }

    @Override public String apiVersion() { return Api.VERSION; }

    @Override public ClassLoader hostClassLoader() { return lp.classLoader; }

    @Override public Application hostApp() {
        if (application != null) return application;
        try {
            if (app instanceof Application) return (Application) app;
            Context ac = app.getApplicationContext();
            if (ac instanceof Application) return (Application) ac;
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Override public java.io.File filesDir() {
        try {
            return app.getFilesDir();
        } catch (Throwable t) {
            return null;
        }
    }

    @Override public String processName() { return lp.processName; }

    @Override public void log(String message) {
        Log.i(XposedEntry.TAG, "[" + id + "] " + message);
        HostChannel.log(app, id, message);
    }

    @Override public String getConfig(String key, String defaultValue) {
        return HostChannel.getConfig(app, id, key, defaultValue);
    }

    @Override public void setConfig(String key, String value) {
        HostChannel.setConfig(app, id, key, value);
    }

    @Override public void putData(String key, String value) {
        HostChannel.putData(app, key, value);
    }

    @Override public void hookMethod(String className, String methodName,
                                     Class<?>[] paramTypes, final HookCallback cb) {
        Object[] args = new Object[paramTypes.length + 1];
        System.arraycopy(paramTypes, 0, args, 0, paramTypes.length);
        args[paramTypes.length] = new de.robv.android.xposed.XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (cb == null) return;
                try {
                    if (cb.before(param.args)) param.setResult(null);
                } catch (Throwable ignored) {}
            }
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (cb != null) try { cb.after(param.args, param.getResult()); } catch (Throwable ignored) {}
            }
        };
        de.robv.android.xposed.XposedHelpers.findAndHookMethod(className, lp.classLoader,
                methodName, args);
    }
}