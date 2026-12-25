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

    private void logHookError(String target, String phase, Throwable t) {
        Log.e(XposedEntry.TAG, "[" + id + "] hook " + phase + " error at " + target, t);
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

    @Override public void hookMethod(final String className, final String methodName,
                                     Class<?>[] paramTypes, final HookCallback cb) {
        final String target = className + "#" + methodName;
        Object[] args = new Object[paramTypes.length + 1];
        System.arraycopy(paramTypes, 0, args, 0, paramTypes.length);
        args[paramTypes.length] = new de.robv.android.xposed.XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (cb == null) return;
                try {
                    if (cb.before(param.args)) param.setResult(null);
                } catch (Throwable t) {
                    logHookError(target, "before", t);
                }
            }
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (cb == null) return;
                try {
                    cb.after(param.args, param.getResult());
                } catch (Throwable t) {
                    logHookError(target, "after", t);
                }
            }
        };
        de.robv.android.xposed.XposedHelpers.findAndHookMethod(className, lp.classLoader,
                methodName, args);
    }

    @Override public void hookMethodEx(final String className, final String methodName,
                                       Class<?>[] paramTypes, final HookCallbackEx cb) {
        final String target = className + "#" + methodName;
        Object[] args = new Object[paramTypes.length + 1];
        System.arraycopy(paramTypes, 0, args, 0, paramTypes.length);
        args[paramTypes.length] = new de.robv.android.xposed.XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (cb == null) return;
                try {
                    if (cb.before(param.thisObject, param.args)) param.setResult(null);
                } catch (Throwable t) {
                    logHookError(target, "before", t);
                }
            }
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (cb == null) return;
                try {
                    cb.after(param.thisObject, param.args, param.getResult());
                } catch (Throwable t) {
                    logHookError(target, "after", t);
                }
            }
        };
        de.robv.android.xposed.XposedHelpers.findAndHookMethod(className, lp.classLoader,
                methodName, args);
    }

    @Override public void hookMethodExResult(final String className, final String methodName,
                                             Class<?>[] paramTypes,
                                             final HookCallbackWithResult cb) {
        final String target = className + "#" + methodName;
        Object[] args = new Object[paramTypes.length + 1];
        System.arraycopy(paramTypes, 0, args, 0, paramTypes.length);
        args[paramTypes.length] = new de.robv.android.xposed.XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (cb == null) return;
                try {
                    if (cb.before(param.thisObject, param.args)) param.setResult(null);
                } catch (Throwable t) {
                    logHookError(target, "before", t);
                }
            }
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (cb == null) return;
                try {
                    Object r = cb.after(param.thisObject, param.args, param.getResult());
                    if (r != PluginContext.KEEP) param.setResult(r);
                } catch (Throwable t) {
                    logHookError(target, "after", t);
                }
            }
        };
        de.robv.android.xposed.XposedHelpers.findAndHookMethod(className, lp.classLoader,
                methodName, args);
    }

    // ===== API v2：统一 hook 契约 =====

    /** 把 Hook 包装成 XC_MethodHook：before/after 都给出全能力的 HookParam。 */
    private de.robv.android.xposed.XC_MethodHook toXc(final String target, final Hook hook) {
        return new de.robv.android.xposed.XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (hook == null) return;
                try {
                    hook.before(new HookParamImpl(param, true));
                } catch (Throwable t) {
                    logHookError(target, "before", t);
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (hook == null) return;
                try {
                    hook.after(new HookParamImpl(param, false));
                } catch (Throwable t) {
                    logHookError(target, "after", t);
                }
            }
        };
    }

    private static final class HookParamImpl implements HookParam {
        private final de.robv.android.xposed.XC_MethodHook.MethodHookParam p;
        private final boolean before;

        HookParamImpl(de.robv.android.xposed.XC_MethodHook.MethodHookParam p, boolean before) {
            this.p = p;
            this.before = before;
        }

        @Override public Object thisObject() { return p.thisObject; }

        @Override public Object[] args() { return p.args; }

        @Override public void setArgs(Object[] newArgs) {
            if (newArgs != null) p.args = newArgs;
        }

        @Override public boolean isBefore() { return before; }

        @Override public Object result() { return p.getResult(); }

        @Override public void setResult(Object result) { p.setResult(result); }

        @Override public Throwable throwable() { return p.getThrowable(); }

        @Override public void setThrowable(Throwable throwable) { p.setThrowable(throwable); }
    }

    @Override public void hook(String className, String methodName, Class<?>[] paramTypes, Hook hook) {
        Object[] args = new Object[paramTypes.length + 1];
        System.arraycopy(paramTypes, 0, args, 0, paramTypes.length);
        args[paramTypes.length] = toXc(className + "#" + methodName, hook);
        de.robv.android.xposed.XposedHelpers.findAndHookMethod(className, lp.classLoader,
                methodName, args);
    }

    @Override public void hookConstructor(String className, Class<?>[] paramTypes, Hook hook) {
        Object[] args = new Object[paramTypes.length + 1];
        System.arraycopy(paramTypes, 0, args, 0, paramTypes.length);
        args[paramTypes.length] = toXc(className + "#<init>", hook);
        de.robv.android.xposed.XposedHelpers.findAndHookConstructor(className, lp.classLoader, args);
    }

    @Override public void hookAllMethods(String className, String methodName, Hook hook) {
        Class<?> cls = de.robv.android.xposed.XposedHelpers.findClass(className, lp.classLoader);
        de.robv.android.xposed.XposedBridge.hookAllMethods(cls, methodName,
                toXc(className + "#" + methodName + "(*)", hook));
    }

    @Override public void hookAllConstructors(String className, Hook hook) {
        Class<?> cls = de.robv.android.xposed.XposedHelpers.findClass(className, lp.classLoader);
        de.robv.android.xposed.XposedBridge.hookAllConstructors(cls,
                toXc(className + "#<init>(*)", hook));
    }

    @Override public Class<?> findClass(String className) throws ClassNotFoundException {
        return Class.forName(className, false, lp.classLoader);
    }
}