package com.operit.qqxposed.workbench;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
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
        return new File("/sdcard/qqxw/data");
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
        return selfUinOf(c, LEGACY);
    }

    /** 取某个 QQ 的个签数据：优先 per-uin 文件，其次 legacy（仅当它就是自己）。 */
    static JSONObject readUin(Context c, String uin) {
        return readUinOf(c, LEGACY, uin);
    }

    // ------------------------------------------------------------ 通用版本（prefix / accountsKey 由页面传）

    static String selfUinOf(Context c, String prefix) {
        JSONObject legacy = readJson(c, prefix);
        return legacy == null ? "" : legacy.optString("uin", "");
    }

    static JSONObject readUinOf(Context c, String prefix, String uin) {
        if (uin == null || uin.isEmpty()) return readJson(c, prefix);
        JSONObject o = readJson(c, prefix + "_" + uin);
        if (o != null) return o;
        if (uin.equals(selfUinOf(c, prefix))) return readJson(c, prefix);
        return null;
    }

    static List<String> accountsOf(Context c, String accountsKey) {
        List<String> out = new ArrayList<String>();
        JSONObject o = readJson(c, accountsKey);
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

    static void saveAccountsOf(Context c, String accountsKey, List<String> uins) {
        try {
            File dir = dataDir(c);
            if (!dir.exists()) dir.mkdirs();
            JSONObject o = new JSONObject();
            JSONArray a = new JSONArray();
            for (String s : uins) a.put(s);
            o.put("uins", a);
            File f = new File(dir, accountsKey + ".json");
            File tmp = new File(dir, accountsKey + ".json.tmp");
            byte[] bytes = o.toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
            }
            if (!tmp.renameTo(f)) {
                // Android /sdcard FUSE 在目标已存在时可能拒绝 renameTo，退回直写避免静默丢数据
                try (FileOutputStream out = new FileOutputStream(f)) {
                    out.write(bytes);
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    static int count(JSONObject root) {
        if (root == null) return 0;
        int n = root.optInt("count", -1);
        JSONArray items = root.optJSONArray("items");
        if (items != null && items.length() > n) n = items.length();
        return Math.max(0, n);
    }

    static List<String> accounts(Context c) {
        return accountsOf(c, ACCOUNTS);
    }

    static void saveAccounts(Context c, List<String> uins) {
        saveAccountsOf(c, ACCOUNTS, uins);
    }
}