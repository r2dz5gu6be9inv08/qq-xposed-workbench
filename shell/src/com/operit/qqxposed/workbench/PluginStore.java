package com.operit.qqxposed.workbench;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;

/** 壳 app 进程侧：插件目录 / 配置文件的读写与元数据解析。 */
public final class PluginStore {

    public static final String AUTHORITY = "com.operit.qqxposed.workbench.provider";
    public static final String BASE_URI = "content://" + AUTHORITY;

    private PluginStore() {}

    public static File pluginsDir(Context c) {
        return new File(c.getFilesDir(), "plugins");
    }

    /** id 会拼进文件名，必须挡住 ../ */
    public static boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}");
    }

    public static File apkFile(Context c, String id) {
        return new File(pluginsDir(c), (validId(id) ? id : "_invalid") + ".apk");
    }

    public static File configFile(Context c) {
        return new File(c.getFilesDir(), "config.json");
    }

    /** 读 config.json；不存在或异常返回 "{}" */
    public static String readConfig(Context c) {
        try {
            File f = configFile(c);
            if (!f.exists()) return "{}";
            return new String(readAll(f), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "{}";
        }
    }

    public static String[] listIds(Context c) {
        File d = pluginsDir(c);
        if (d == null || !d.isDirectory()) return new String[0];
        File[] fs = d.listFiles();
        if (fs == null) return new String[0];
        java.util.ArrayList<String> ids = new java.util.ArrayList<>();
        for (File f : fs) {
            String n = f.getName();
            if (n.endsWith(".apk")) ids.add(n.substring(0, n.length() - 4));
        }
        return ids.toArray(new String[0]);
    }

    public static final class Meta {
        public String id;
        public String entry;
        public String api;
        public String label;
        public String testedTargetPackage;
        public String testedTargetVersion;
        /** 支持的 QQ 版本区间（qxw-target-versions；没写则回退到旧的 tested-target-version） */
        public String targetVersions = "";
    }

    /** 原子写 config.json（tmp + rename）。同时镜像一份到 /sdcard/qqxw/config.json 给 QQ 进程读。 */
    public static void writeConfig(Context c, String json) {
        try {
            File f = configFile(c);
            File tmp = new File(f.getParentFile(), "config.json.tmp");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable ignored) {
        }
        syncShare(c);
    }

    /**
     * 把 config.json + 插件 APK 镜像到 /sdcard/qqxw（QQ 进程直接读文件，不再走 ContentProvider）。
     * 每次配置变动 / 导入插件后调一次，很便宜（几个文件 stat + 拷贝）。
     */
    public static void syncShare(Context c) {
        try {
            File dir = new File(SharePrefs.ROOT);
            if (!dir.exists()) dir.mkdirs();
            writeAtomic(new File(dir, "config.json"), readConfig(c).getBytes(StandardCharsets.UTF_8));
            File pd = new File(dir, "plugins");
            if (!pd.exists()) pd.mkdirs();
            for (String id : listIds(c)) {
                File src = apkFile(c, id);
                if (!src.exists()) continue;
                File dst = new File(pd, id + ".apk");
                if (dst.exists() && dst.length() == src.length()
                        && dst.lastModified() >= src.lastModified()) continue;
                writeAtomic(dst, readAll(src));
            }
        } catch (Throwable ignored) {
        }
    }

    private static void writeAtomic(File f, byte[] data) {
        try {
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            File tmp = new File(dir, f.getName() + ".tmp");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                out.write(data);
            }
            if (!tmp.renameTo(f)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    public static Meta meta(Context c, String id) {
        File f = apkFile(c, id);
        if (!f.exists()) return null;
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), PackageManager.GET_META_DATA);
            if (pi == null || pi.applicationInfo == null) return null;
            Bundle md = pi.applicationInfo.metaData;
            if (md == null) return null;
            if (!"true".equals(String.valueOf(md.get("qxw-plugin")))) return null;
            Meta m = new Meta();
            m.id = md.getString("qxw-plugin-id");
            m.entry = md.getString("qxw-entry");
            try {
                m.label = String.valueOf(pi.applicationInfo.loadLabel(pm));
            } catch (Throwable ignored) {
            }
            // aapt2 会把纯数字的 android:value 编译成 int，getString 会返回 null
            Object api = md.get("qxw-api-version");
            m.api = api == null ? null : String.valueOf(api);
            Object testedPackage = md.get("qxw-tested-target-package");
            m.testedTargetPackage = testedPackage == null ? null : String.valueOf(testedPackage);
            Object testedVersion = md.get("qxw-tested-target-version");
            m.testedTargetVersion = testedVersion == null ? null : String.valueOf(testedVersion);
            // 支持的 QQ 版本：新键优先，没写就回退到旧的测试基准版本（单个精确版本）
            Object targetVersions = md.get(QqCompat.META_VERSIONS);
            String tv = targetVersions == null ? null : String.valueOf(targetVersions).trim();
            if (tv == null || tv.isEmpty()) {
                tv = m.testedTargetVersion == null ? "" : m.testedTargetVersion.trim();
            }
            m.targetVersions = tv == null ? "" : tv;
            if (m.id == null || m.entry == null) return null;
            return m;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 插件 APK 自己的图标（头像）；取不到返回 null。 */
    public static android.graphics.drawable.Drawable loadIcon(Context c, String id) {
        File f = apkFile(c, id);
        if (!f.exists()) return null;
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
            if (pi == null || pi.applicationInfo == null) return null;
            if (pi.applicationInfo.icon == 0) return null;
            pi.applicationInfo.sourceDir = f.getAbsolutePath();
            pi.applicationInfo.publicSourceDir = f.getAbsolutePath();
            return pi.applicationInfo.loadIcon(pm);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 读取插件 APK 里 assets/qxw-panel.json（插件自声明的配置面板 schema），无则 null。 */
    public static String readPanelSchema(Context c, String id) {
        File f = apkFile(c, id);
        if (!f.exists()) return null;
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(f)) {
            java.util.zip.ZipEntry e = z.getEntry("assets/qxw-panel.json");
            if (e == null) return null;
            try (java.io.InputStream in = z.getInputStream(e)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (Throwable t) {
            return null;
        }
    }

    static byte[] readAll(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}