package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Toast;

import com.operit.qqxposed.api.Api;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;

/**
 * 导入插件 APK（主页面 FAB / 分组 picker 左下角共用同一套逻辑）：
 *   SAF 选文件 → 校验 meta（qxw-plugin / id / entry / api）→ 落盘 files/plugins/<id>.apk
 *   → 自动启用 → 同步 /sdcard/qqxw/plugins。
 * 调用方在 onActivityResult 收到 {@link #REQ_PICK} 后调 {@link #importFromUri}，然后自己 reload。
 */
public final class PluginImport {

    public static final int REQ_PICK = 1001;

    private PluginImport() {}

    /** 拉起系统文件选择器（SAF）。 */
    public static void start(Activity act) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        act.startActivityForResult(i, REQ_PICK);
    }

    /** 导入成功返回插件 id；失败返回 null（原因已 toast）。 */
    public static String importFromUri(Activity act, Uri uri) {
        File tmp = new File(act.getCacheDir(), "import.tmp.apk");
        try (InputStream in = act.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(tmp)) {
            if (in == null) {
                toast(act, act.getString(R.string.import_read_fail));
                return null;
            }
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Throwable t) {
            toast(act, act.getString(R.string.import_read_fail_msg, String.valueOf(t)));
            return null;
        }
        try {
            PackageManager pm = act.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(tmp.getAbsolutePath(), PackageManager.GET_META_DATA);
            Bundle md = (pi == null || pi.applicationInfo == null) ? null : pi.applicationInfo.metaData;
            if (md == null || !"true".equals(String.valueOf(md.get("qxw-plugin")))) {
                toast(act, act.getString(R.string.import_not_plugin));
                tmp.delete();
                return null;
            }
            String id = md.getString(Api.META_ID);
            String entry = md.getString(Api.META_ENTRY);
            Object api = md.get(Api.META_API_VERSION);
            if (!PluginStore.validId(id) || TextUtils.isEmpty(entry) || api == null) {
                toast(act, act.getString(R.string.import_meta_incomplete));
                tmp.delete();
                return null;
            }
            if (!Api.compatible(String.valueOf(api))) {
                toast(act, act.getString(R.string.import_api_mismatch, String.valueOf(api)));
                tmp.delete();
                return null;
            }
            File dst = PluginStore.apkFile(act, id);
            if (dst.getParentFile() != null) dst.getParentFile().mkdirs();
            if (!tmp.renameTo(dst)) {
                try (FileInputStream fin = new FileInputStream(tmp);
                     FileOutputStream fout = new FileOutputStream(dst)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = fin.read(buf)) > 0) fout.write(buf, 0, n);
                }
                tmp.delete();
            }
            // 支持的 QQ 版本必须声明：没写也能装，但导入时提醒一句（列表里会显示未验证）
            Object declaredVersions = md.get(QqCompat.META_VERSIONS);
            if (declaredVersions == null) declaredVersions = md.get(QqCompat.META_VERSIONS_LEGACY);
            boolean hasVersions = declaredVersions != null
                    && !String.valueOf(declaredVersions).trim().isEmpty();
            toast(act, act.getString(hasVersions
                    ? R.string.import_ok : R.string.import_ok_no_versions, id));
            // 导入即启用（面板里的启用开关已移除）
            try {
                JSONObject c = WorkbenchData.cfg(act);
                List<String> en = WorkbenchData.enabled(c);
                if (!en.contains(id)) en.add(id);
                WorkbenchData.setEnabled(c, en);
                WorkbenchData.save(act, c);
            } catch (Throwable ignored) {}
            PluginStore.syncShare(act);   // 新插件 APK 同步到 /sdcard/qqxw/plugins
            return id;
        } catch (Throwable t) {
            toast(act, act.getString(R.string.import_fail, String.valueOf(t)));
            return null;
        }
    }

    private static void toast(Activity act, String msg) {
        Toast.makeText(act, msg, Toast.LENGTH_SHORT).show();
    }
}
