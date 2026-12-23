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

    /** 带 thisObject 的 hook 回调（用于需要拿到被 hook 对象本身的场景，如 ViewHolder）。 */
    interface HookCallbackEx {
        /** before 返回 true 表示跳过原方法。 */
        boolean before(Object thisObject, Object[] args);
        void after(Object thisObject, Object[] args, Object result);
    }

    /** 在宿主类加载器里给 className.methodName 挂钩子。 */
    void hookMethod(String className, String methodName, Class<?>[] paramTypes, HookCallback callback);

    /** 同 hookMethod，但回调里额外带上被 hook 的 thisObject。 */
    void hookMethodEx(String className, String methodName, Class<?>[] paramTypes, HookCallbackEx callback);

    /** 可改写返回值的 hook 回调。after 返回 {@link #KEEP} 表示保留原结果。 */
    interface HookCallbackWithResult {
        /** before 返回 true 表示跳过原方法（壳会调用 param.setResult(null)）。 */
        boolean before(Object thisObject, Object[] args);

        /** 返回值用于替换原方法结果；返回 KEEP 则维持原结果不变。 */
        Object after(Object thisObject, Object[] args, Object result);
    }

    /** after 回调的哨兵值：表示不修改原方法结果。 */
    Object KEEP = new Object();

    /** 同 hookMethodEx，但 after 的返回值可以替换原方法结果。 */
    void hookMethodExResult(String className, String methodName, Class<?>[] paramTypes,
                            HookCallbackWithResult callback);

    /** 把一段数据交给壳（工作台 app 侧存为 files/data/&lt;key&gt;.json，供工作台 UI 读）。 */
    void putData(String key, String value);

    // ===== API v2：统一 hook 契约（一次封口，后续加插件不再改壳） =====

    /** 统一 hook 回调参数：before / after 两个阶段都通过它读改实参、结果与异常。 */
    interface HookParam {
        Object thisObject();

        Object[] args();

        void setArgs(Object[] newArgs);

        boolean isBefore();

        Object result();

        void setResult(Object result);

        Throwable throwable();

        void setThrowable(Throwable throwable);
    }

    /** 全能力 hook 回调。两个阶段都可省略；before 里 setResult 即跳过原方法。 */
    interface Hook {
        default void before(HookParam param) throws Throwable {}

        default void after(HookParam param) throws Throwable {}
    }

    /** hook 指定方法（任意参数类型）。 */
    void hook(String className, String methodName, Class<?>[] paramTypes, Hook hook);

    /** hook 构造器。 */
    void hookConstructor(String className, Class<?>[] paramTypes, Hook hook);

    /** hook 同名全部重载。 */
    void hookAllMethods(String className, String methodName, Hook hook);

    /** hook 全部构造器。 */
    void hookAllConstructors(String className, Hook hook);

    /** 在宿主类加载器里查找类（等价 Class.forName(name, false, hostClassLoader())）。 */
    Class<?> findClass(String className) throws ClassNotFoundException;
}
