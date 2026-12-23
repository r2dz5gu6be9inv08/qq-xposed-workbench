package com.operit.qqxposed.workbench;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 历史个签数据（壳 files/data/ 下，插件 putData 写入）与已保存 QQ 列表。 */
final class SignStore {

    static final String LEGACY = "signature_history";
    static final String ACCOUNTS = "signature_accounts";

    private SignStore() {}

    static File dataDir(Context c) {
        return new File(c.getFilesDir(), "data");
    }

    static JSONObject readJson(Context c, String key) {
        try {
            File f = new File(dataDir(c), key + ".json");
            if (!f.exists()) return null;
            return new JSONObject(new String(PluginStore.readAll(f), StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return null;
        }
    }

    /** 当前登录的 QQ（由插件写进 legacy 数据文件的 uin 字段）。 */
    static String selfUin(Context c) {
        JSONObject legacy = readJson(c, LEGACY);
        return legacy == null ? "" : legacy.optString("uin", "");
    }

    /** 取某个 QQ 的个签数据：优先 per-uin 文件，其次 legacy（仅当它就是自己）。 */
    static JSONObject readUin(Context c, String uin) {
        if (uin == null || uin.isEmpty()) return readJson(c, LEGACY);
        JSONObject o = readJson(c, LEGACY + "_" + uin);
        if (o != null) return o;
        if (uin.equals(selfUin(c))) return readJson(c, LEGACY);
        return null;
    }

    static int count(JSONObject root) {
        if (root == null) return 0;
        int n = root.optInt("count", -1);
        JSONArray items = root.optJSONArray("items");
        if (items != null && items.length() > n) n = items.length();
        return Math.max(0, n);
    }

    static List<String> accounts(Context c) {
        List<String> out = new ArrayList<String>();
        JSONObject o = readJson(c, ACCOUNTS);
        if (o != null) {
            JSONArray a = o.optJSONArray("uins");
            if (a != null) {
                for (int i = 0; i < a.length(); i++) {
                    String s = a.optString(i, "");
                    if (!s.isEmpty() && !out.contains(s)) out.add(s);
                }
            }
        }
        return out;
    }

    static void saveAccounts(Context c, List<String> uins) {
        try {
            File dir = dataDir(c);
            if (!dir.exists()) dir.mkdirs();
            JSONObject o = new JSONObject();
            JSONArray a = new JSONArray();
            for (String s : uins) a.put(s);
            o.put("uins", a);
            File f = new File(dir, ACCOUNTS + ".json");
            File tmp = new File(dir, ACCOUNTS + ".json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable ignored) {
        }
    }
}