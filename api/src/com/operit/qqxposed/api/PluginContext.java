package com.operit.qqxposed.api;

import android.app.Application;

/** 壳注入给插件的运行时上下文。 */
public interface PluginContext {

    String pluginId();

    String apiVersion();

    /** 当前进程名（com.tencent.mobileqq / com.tencent.mobileqq:MSF 等） */
    String processName();

    /** QQ 的 lpparam.classLoader（XposedHelpers.findClass 必须传它） */
    ClassLoader hostClassLoader();

    /** QQ Application；可能为 null，插件需容忍 */
    Application hostApp();

    /** QQ 的 files 目录（等价 hostApp().getFilesDir()，但 hostApp() 为 null 时也能用） */
    java.io.File filesDir();

    void log(String message);

    String getConfig(String key, String defaultValue);

    void setConfig(String key, String value);

    /** 方法 hook 回调（不暴露 Xposed 类型，插件侧无需依赖 Xposed API 类）。 */
    interface HookCallback {
        /** before 返回 true 表示跳过原方法（壳会调用 param.setResult(null)）。 */
        boolean before(Object[] args);
        void after(Object[] args, Object result);
    }

    /** 在宿主类加载器里给 className.methodName 挂钩子。 */
    void hookMethod(String className, String methodName, Class<?>[] paramTypes, HookCallback callback);

    /** 把一段数据交给壳（工作台 app 侧存为 files/data/&lt;key&gt;.json，供工作台 UI 读）。 */
    void putData(String key, String value);
}
