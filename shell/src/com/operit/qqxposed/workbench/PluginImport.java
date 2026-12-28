package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.widget.Toast;

import com.operit.qqxposed.api.Api;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 导入（安装）插件 / 分组。主页面 FAB 与分组 picker 左下角共用同一套逻辑。
 *
 * 可一次选多个文件（SAF 多选），支持三种文件：
 *   .apk  单个插件 → 校验 meta → files/plugins/<id>.apk → 自动启用
 *   .json 分组包   → {"groups":[{name, plugins, groups:[…]}]}；也认 [ {...} ] / 单个 {name,plugins}
 *   .zip  组合包   → 包内 *.apk 与 *.json（含 AndroidManifest.xml 的当 apk 处理）
 * 一个 zip 里可以同时放若干插件 + 若干分组（可嵌套子组）= 「分组+插件」。
 *
 * 分组导入规则：新建分组对象（新 gid，重名自动加 " 2"），引用的插件 id 必须已安装（同一批 zip 里
 * 的 apk 会先落盘），未安装的 id 会被跳过并计入「跳过」。
 *
 * 导出：exportGroupZip(单个分组) / exportAllZip(全部) → /sdcard/Download/qqxw-*.zip
 *   zip: groups.json + <pluginId>.apk；可直接被同一套导入逻辑读回。
 */
public final class PluginImport {
    public static final int REQ_PICK = 1001;

    /** 最近一次导出失败的原因（导出在后台线程跑，由调用方在 UI 线程 toast）。 */
    public static volatile String lastExportError;


    /** 导入结果：数量汇总 + 跳过计数（用来拼一条总结 toast）。 */
    public static final class Result {
        public final List<String> pluginIds = new ArrayList<String>();
        public final List<String> groupNames = new ArrayList<String>();
        public int skipped;       // 无法识别的条目 / 未安装的插件 id / 非法的 apk
        public int noVersions;    // 未声明 qxw-target-versions 的插件数
        public String error;      // 致命错误（读文件失败等）

        public boolean ok() {
            return !pluginIds.isEmpty() || !groupNames.isEmpty();
        }
    }

    private PluginImport() {}

    /** 拉起系统文件选择器（SAF，允许多选）。 */
    public static void start(Activity act) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        act.startActivityForResult(i, REQ_PICK);
    }

    /** 从 onActivityResult 的 Intent 收集全部 uri（多选 clipData 优先，其次 data.getData()）。 */
    public static List<Uri> urisFromIntent(Intent data) {
        List<Uri> out = new ArrayList<Uri>();
        if (data == null) return out;
        try {
            ClipData cd = data.getClipData();
            if (cd != null) {
                for (int i = 0; i < cd.getItemCount(); i++) {
                    ClipData.Item it = cd.getItemAt(i);
                    Uri u = it == null ? null : it.getUri();
                    if (u != null) out.add(u);
                }
            }
        } catch (Throwable ignored) {}
        if (out.isEmpty()) {
            Uri u = data.getData();
            if (u != null) out.add(u);
        }
        return out;
    }

    /** 兼容旧调用：单 uri 导入，返回第一个导入的插件 id（没有则 null）。 */
    public static String importFromUri(Activity act, Uri uri) {
        if (uri == null) return null;
        List<Uri> one = new ArrayList<Uri>();
        one.add(uri);
        Result r = importUris(act, one);
        return r.pluginIds.isEmpty() ? null : r.pluginIds.get(0);
    }

    /** 统一入口：多选 apk / json / zip 都可进来。 */
    public static Result importUris(Activity act, List<Uri> uris) {
        Result r = new Result();
        if (uris == null || uris.isEmpty()) {
            toast(act, act.getString(R.string.import_summary_empty));
            return r;
        }
        List<File> apks = new ArrayList<File>();
        List<String> jsons = new ArrayList<String>();

        int n = 0;
        for (Uri uri : uris) {
            if (uri == null) continue;
            File tmp = new File(act.getCacheDir(), "import_" + (n++) + ".tmp");
            if (!copyUri(act, uri, tmp)) {
                r.skipped++;
                continue;
            }
            classify(act, tmp, apks, jsons, r);
        }

        // 先装插件（分组里引用的 id 必须是已安装插件；同一批 zip 里的 apk 先落盘）
        for (File f : apks) addApk(act, f, r);
        // 再建分组
        for (String json : jsons) addGroupsJson(act, json, r);

        finalizeImport(act, r);
        toastSummary(act, r);
        return r;
    }

    // ------------------------------------------------------------ classify

    private static void classify(Activity act, File f, List<File> apks, List<String> jsons, Result r) {
        if (isZipFile(f)) {
            if (zipHasEntry(f, "AndroidManifest.xml")) {   // apk 本身就是 zip
                apks.add(f);
                return;
            }
            unpackZip(act, f, apks, jsons, r);
            return;
        }
        String text = readText(f);
        if (text != null) {
            String t = text.trim();
            if (t.startsWith("{") || t.startsWith("[")) {   // 分组 json
                jsons.add(text);
                return;
            }
        }
        apks.add(f);   // 兜底当 apk；不是插件会在 addApk 里 toast
    }

    private static boolean isZipFile(File f) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] h = new byte[4];
            int n = in.read(h);
            return n == 4 && h[0] == 'P' && h[1] == 'K'
                    && ((h[2] == 3 && h[3] == 4) || (h[2] == 5 && h[3] == 6));
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean zipHasEntry(File f, String name) {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(f)) {
            return z.getEntry(name) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void unpackZip(Activity act, File zip, List<File> apks,
                                  List<String> jsons, Result r) {
        File dir = new File(act.getCacheDir(), "import_unzip");
        deleteTree(dir);
        dir.mkdirs();
        int n = 0;
        try (ZipInputStream zin = new ZipInputStream(new FileInputStream(zip))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = e.getName();
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".apk")) {
                    File out = new File(dir, "u" + (n++) + ".apk");
                    copyStream(zin, out);
                    apks.add(out);
                } else if (lower.endsWith(".json")) {
                    String t = readStreamText(zin);
                    if (t != null) jsons.add(t);
                } else {
                    r.skipped++;
                }
            }
        } catch (Throwable t) {
            r.error = String.valueOf(t);
        }
    }

    // ------------------------------------------------------------ apk

    private static void addApk(Activity act, File tmp, Result r) {
        try {
            PackageManager pm = act.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(tmp.getAbsolutePath(),
                    PackageManager.GET_META_DATA);
            Bundle md = (pi == null || pi.applicationInfo == null)
                    ? null : pi.applicationInfo.metaData;
            if (md == null || !"true".equals(String.valueOf(md.get("qxw-plugin")))) {
                toast(act, act.getString(R.string.import_not_plugin));
                r.skipped++;
                tmp.delete();
                return;
            }
            String id = md.getString(Api.META_ID);
            String entry = md.getString(Api.META_ENTRY);
            Object api = md.get(Api.META_API_VERSION);
            if (!PluginStore.validId(id) || TextUtils.isEmpty(entry) || api == null) {
                toast(act, act.getString(R.string.import_meta_incomplete));
                r.skipped++;
                tmp.delete();
                return;
            }
            if (!Api.compatible(String.valueOf(api))) {
                toast(act, act.getString(R.string.import_api_mismatch, String.valueOf(api)));
                r.skipped++;
                tmp.delete();
                return;
            }
            File dst = PluginStore.apkFile(act, id);
            if (dst.getParentFile() != null) dst.getParentFile().mkdirs();
            if (!tmp.renameTo(dst)) {
                copyFile(tmp, dst);
                tmp.delete();
            }
            r.pluginIds.add(id);
            // 支持的 QQ 版本必须声明：没写也能装，但计数提醒一句（列表里会显示未验证）
            Object declaredVersions = md.get(QqCompat.META_VERSIONS);
            if (declaredVersions == null) declaredVersions = md.get(QqCompat.META_VERSIONS_LEGACY);
            if (declaredVersions == null
                    || String.valueOf(declaredVersions).trim().isEmpty()) {
                r.noVersions++;
            }
        } catch (Throwable t) {
            toast(act, act.getString(R.string.import_fail, String.valueOf(t)));
            r.skipped++;
        }
    }

    // ------------------------------------------------------------ groups json

    private static void addGroupsJson(Activity act, String text, Result r) {
        if (TextUtils.isEmpty(text)) return;
        try {
            String t = text.trim();
            Object root = t.startsWith("[") ? (Object) new JSONArray(t) : (Object) new JSONObject(t);
            JSONArray groupArr = null;
            if (root instanceof JSONArray) {
                groupArr = (JSONArray) root;
            } else {
                JSONObject o = (JSONObject) root;
                if (o.optJSONArray("groups") != null) groupArr = o.optJSONArray("groups");
                else if (looksLikeGroup(o)) groupArr = new JSONArray().put(o);
            }
            if (groupArr == null) {
                r.skipped++;
                return;
            }
            JSONObject cfg = WorkbenchData.cfg(act);
            Set<String> valid = new LinkedHashSet<String>();
            for (String id : PluginStore.listIds(act)) valid.add(id);
            for (String id : r.pluginIds) valid.add(id);
            boolean changed = false;
            for (int i = 0; i < groupArr.length(); i++) {
                JSONObject g = groupArr.optJSONObject(i);
                if (g == null) { r.skipped++; continue; }
                if (addGroupTree(cfg, g, valid, r, true) != null) changed = true;
            }
            if (changed) WorkbenchData.save(act, cfg);
        } catch (Throwable t) {
            r.skipped++;
        }
    }

    private static boolean looksLikeGroup(JSONObject o) {
        return o.has("name") || o.has("plugins") || o.has("items") || o.has("groups");
    }

    /** 递归把一个分组树写进 cfg；返回新建分组的 gid（失败 null）。 */
    private static String addGroupTree(JSONObject cfg, JSONObject src, Set<String> valid,
                                       Result r, boolean topLevel) {
        String name = src.optString("name", "").trim();
        if (name.isEmpty()) name = "Group";
        name = uniqueGroupName(cfg, name);
        String gid = freshGroupId(cfg);
        JSONArray items = new JSONArray();
        JSONObject g = new JSONObject();
        try {
            g.put("id", gid);
            g.put("name", name);
            g.put("items", items);
            WorkbenchData.groups(cfg).put(g);
            if (topLevel) WorkbenchData.root(cfg).put("g:" + gid);
        } catch (Throwable ignored) {
            return null;
        }
        JSONArray ps = src.optJSONArray("plugins");
        if (ps == null) ps = src.optJSONArray("items");
        if (ps != null) {
            for (int i = 0; i < ps.length(); i++) {
                String pid = ps.optString(i, "").trim();
                if (pid.startsWith("p:")) pid = pid.substring(2);
                if (pid.isEmpty() || pid.startsWith("g:")) continue;
                if (!valid.contains(pid)) { r.skipped++; continue; }
                try { items.put("p:" + pid); } catch (Throwable ignored) {}
            }
        }
        JSONArray children = src.optJSONArray("groups");
        if (children != null) {
            for (int i = 0; i < children.length(); i++) {
                JSONObject ch = children.optJSONObject(i);
                if (ch == null) continue;
                String cgid = addGroupTree(cfg, ch, valid, r, false);
                if (cgid != null) {
                    try { items.put("g:" + cgid); } catch (Throwable ignored) {}
                }
            }
        }
        r.groupNames.add(name);
        return gid;
    }

    private static String uniqueGroupName(JSONObject cfg, String desired) {
        Set<String> names = new HashSet<String>();
        JSONArray gs = WorkbenchData.groups(cfg);
        for (int i = 0; i < gs.length(); i++) {
            JSONObject g = gs.optJSONObject(i);
            if (g != null) names.add(g.optString("name", ""));
        }
        if (!names.contains(desired)) return desired;
        for (int n = 2; n < 10000; n++) {
            String cand = desired + " " + n;
            if (!names.contains(cand)) return cand;
        }
        return desired + " " + System.currentTimeMillis();
    }

    private static String freshGroupId(JSONObject cfg) {
        JSONArray gs = WorkbenchData.groups(cfg);
        int n = 0;
        while (true) {
            String gid = WorkbenchData.newGroupId();
            if (n > 0) gid = gid + "_" + n;
            if (WorkbenchData.findGroup(gs, gid) == null) return gid;
            n++;
        }
    }

    // ------------------------------------------------------------ finalize

    private static void finalizeImport(Activity act, Result r) {
        try {
            JSONObject c = WorkbenchData.cfg(act);
            List<String> en = WorkbenchData.enabled(c);
            boolean changed = false;
            for (String id : r.pluginIds) {
                if (!en.contains(id)) { en.add(id); changed = true; }
            }
            if (changed) {
                WorkbenchData.setEnabled(c, en);
                WorkbenchData.save(act, c);
            }
        } catch (Throwable ignored) {}
        PluginStore.syncShare(act);   // 新插件 APK 同步到 /sdcard/qqxw/plugins
    }

    private static void toastSummary(Activity act, Result r) {
        if (!r.ok()) {
            if (r.error != null) toast(act, act.getString(R.string.import_fail, r.error));
            else toast(act, act.getString(R.string.import_summary_empty));
            return;
        }
        int np = r.pluginIds.size();
        int ng = r.groupNames.size();
        String msg;
        if (np > 0 && ng > 0) msg = act.getString(R.string.import_summary_both, np, ng);
        else if (np > 0) msg = act.getString(R.string.import_summary_plugins, np);
        else msg = act.getString(R.string.import_summary_groups, ng);
        if (r.noVersions > 0) msg += act.getString(R.string.import_summary_no_versions, r.noVersions);
        if (r.skipped > 0) msg += act.getString(R.string.import_summary_skipped, r.skipped);
        toast(act, msg);
    }

    // ------------------------------------------------------------ export

    /** 导出一个分组（含嵌套子组 + 其下的插件 APK）为 zip；返回落盘路径，失败 null。 */
    public static String exportGroupZip(Activity act, String gid, String defaultName) {
        try {
            JSONObject cfg = WorkbenchData.cfg(act);
            JSONObject tree = groupTree(act, cfg, gid, new LinkedHashSet<String>());
            if (tree == null) return null;
            JSONArray groups = new JSONArray();
            groups.put(tree);
            String base = defaultName;
            if (base == null || base.trim().isEmpty()) base = "group";
            return writeBundleZip(act, base, groups);
        } catch (Throwable t) {
            lastExportError = String.valueOf(t);
            return null;
        }
    }

    /** 导出全部：所有分组（树）+ 所有已安装插件 APK。 */
    public static String exportAllZip(Activity act) {
        try {
            JSONObject cfg = WorkbenchData.cfg(act);
            JSONArray groups = new JSONArray();
            Set<String> ids = new LinkedHashSet<String>();
            JSONArray all = WorkbenchData.groups(cfg);
            Set<String> used = new HashSet<String>();
            // 每个顶层分组（root 里的 g:xxx）导出成树，其余孤立分组也带上
            JSONArray root = WorkbenchData.root(cfg);
            for (int i = 0; i < root.length(); i++) {
                String e = root.optString(i, "");
                if (!e.startsWith("g:")) continue;
                String gid = e.substring(2);
                if (!used.add(gid)) continue;
                JSONObject tree = groupTree(act, cfg, gid, ids);
                if (tree != null) groups.put(tree);
            }
            for (int i = 0; i < all.length(); i++) {
                JSONObject g = all.optJSONObject(i);
                if (g == null) continue;
                String gid = g.optString("id", "");
                if (gid.isEmpty() || !used.add(gid)) continue;
                JSONObject tree = groupTree(act, cfg, gid, ids);
                if (tree != null) groups.put(tree);
            }
            for (String id : PluginStore.listIds(act)) ids.add(id);
            return writeBundleZip(act, "all", groups);
        } catch (Throwable t) {
            lastExportError = String.valueOf(t);
            return null;
        }
    }

    private static JSONObject groupTree(Activity act, JSONObject cfg, String gid, Set<String> ids) {
        JSONObject g = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
        if (g == null) return null;
        JSONObject out = new JSONObject();
        try {
            out.put("name", g.optString("name", ""));
            JSONArray plugins = new JSONArray();
            JSONArray children = new JSONArray();
            JSONArray items = WorkbenchData.groupItems(g);
            for (int i = 0; i < items.length(); i++) {
                String e = items.optString(i, "");
                if (e.startsWith("p:")) {
                    String id = e.substring(2);
                    if (id.isEmpty()) continue;
                    if (!PluginStore.apkFile(act, id).exists()) continue;
                    plugins.put(id);
                    ids.add(id);
                } else if (e.startsWith("g:")) {
                    JSONObject ch = groupTree(act, cfg, e.substring(2), ids);
                    if (ch != null) children.put(ch);
                }
            }
            out.put("plugins", plugins);
            out.put("groups", children);
        } catch (Throwable ignored) {}
        return out;
    }

    private static String writeBundleZip(Activity act, String baseName, JSONArray groups)
            throws Exception {
        Set<String> ids = new LinkedHashSet<String>();
        collectIds(groups, ids);
        JSONObject bundle = new JSONObject();
        bundle.put("qxwBundle", 1);
        bundle.put("exportedAt", System.currentTimeMillis());
        bundle.put("groups", groups);

        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (dir != null && !dir.exists()) dir.mkdirs();
        String safe = baseName.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (safe.isEmpty()) safe = "bundle";
        File out = new File(dir, "qqxw-" + safe + ".zip");
        int n = 2;
        while (out.exists()) {
            out = new File(dir, "qqxw-" + safe + "_" + (n++) + ".zip");
        }
        try (ZipOutputStream zo = new ZipOutputStream(new FileOutputStream(out))) {
            zo.putNextEntry(new ZipEntry("groups.json"));
            zo.write(bundle.toString().getBytes(StandardCharsets.UTF_8));
            zo.closeEntry();
            for (String id : ids) {
                File apk = PluginStore.apkFile(act, id);
                if (!apk.exists()) continue;
                zo.putNextEntry(new ZipEntry(id + ".apk"));
                try (InputStream in = new FileInputStream(apk)) {
                    byte[] buf = new byte[16384];
                    int n2;
                    while ((n2 = in.read(buf)) > 0) zo.write(buf, 0, n2);
                }
                zo.closeEntry();
            }
        }
        return out.getAbsolutePath();
    }

    private static void collectIds(JSONArray groups, Set<String> ids) {
        if (groups == null) return;
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.optJSONObject(i);
            if (g == null) continue;
            JSONArray ps = g.optJSONArray("plugins");
            if (ps != null) {
                for (int j = 0; j < ps.length(); j++) {
                    String id = ps.optString(j, "");
                    if (!id.isEmpty()) ids.add(id);
                }
            }
            collectIds(g.optJSONArray("groups"), ids);
        }
    }

    // ------------------------------------------------------------ io util

    private static boolean copyUri(Activity act, Uri uri, File dst) {
        try (InputStream in = act.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(dst)) {
            if (in == null) {
                toast(act, act.getString(R.string.import_read_fail));
                return false;
            }
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return true;
        } catch (Throwable t) {
            toast(act, act.getString(R.string.import_read_fail_msg, String.valueOf(t)));
            return false;
        }
    }

    private static void copyStream(InputStream in, File dst) throws Exception {
        try (OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static void copyFile(File src, File dst) {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Throwable ignored) {}
    }

    private static String readText(File f) {
        try (InputStream in = new FileInputStream(f)) {
            return readStreamText(in);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String readStreamText(InputStream in) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] cs = f.listFiles();
            if (cs != null) for (File c : cs) deleteTree(c);
        }
        f.delete();
    }

    private static void toast(Activity act, String msg) {
        Toast.makeText(act, msg, Toast.LENGTH_SHORT).show();
    }
}