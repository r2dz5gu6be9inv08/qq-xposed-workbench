package com.operit.qqxposed.workbench;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 工作台配置（config.json）：
 *   enabled: ["pluginId", ...]
 *   names:   {"pluginId": "自定义名称"}
 *   groups:  [{"id":"g_x", "name":"分组名", "plugins":["pluginId",...]}]
 *   root:    ["p:pluginId", "g:groupId", ...]  根级顺序
 */
public final class WorkbenchData {

    private WorkbenchData() {}

    public static JSONObject cfg(Context c) {
        try {
            return new JSONObject(PluginStore.readConfig(c));
        } catch (Throwable t) {
            // 损坏的配置先留底，避免随后的 save 把它覆盖掉
            java.io.File f = PluginStore.configFile(c);
            f.renameTo(new java.io.File(f.getPath() + ".bad"));
            return new JSONObject();
        }
    }

    public static void save(Context c, JSONObject cfg) {
        PluginStore.writeConfig(c, cfg.toString());
    }

    public static JSONArray groups(JSONObject cfg) {
        JSONArray g = cfg.optJSONArray("groups");
        if (g == null) {
            g = new JSONArray();
            try { cfg.put("groups", g); } catch (Throwable ignored) {}
        }
        return g;
    }

    public static JSONArray root(JSONObject cfg) {
        JSONArray r = cfg.optJSONArray("root");
        if (r == null) {
            r = new JSONArray();
            try { cfg.put("root", r); } catch (Throwable ignored) {}
        }
        return r;
    }

    public static List<String> enabled(JSONObject cfg) {
        List<String> out = new ArrayList<String>();
        JSONArray a = cfg.optJSONArray("enabled");
        if (a != null) {
            for (int i = 0; i < a.length(); i++) {
                String s = a.optString(i, "");
                if (!s.isEmpty()) out.add(s);
            }
        }
        return out;
    }

    public static void setEnabled(JSONObject cfg, List<String> list) {
        JSONArray a = new JSONArray();
        for (String s : list) a.put(s);
        try { cfg.put("enabled", a); } catch (Throwable ignored) {}
    }

    public static String customName(JSONObject cfg, String id) {
        JSONObject names = cfg.optJSONObject("names");
        if (names != null) {
            String n = names.optString(id, "");
            if (!n.isEmpty()) return n;
        }
        return null;
    }

    public static void setCustomName(JSONObject cfg, String id, String name) {
        JSONObject names = cfg.optJSONObject("names");
        if (names == null) {
            names = new JSONObject();
            try { cfg.put("names", names); } catch (Throwable ignored) {}
        }
        try {
            if (name == null || name.trim().isEmpty()) names.remove(id);
            else names.put(id, name.trim());
        } catch (Throwable ignored) {}
    }

    public static JSONObject findGroup(JSONArray groups, String gid) {
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.optJSONObject(i);
            if (g != null && gid.equals(g.optString("id"))) return g;
        }
        return null;
    }

    public static JSONArray groupPlugins(JSONObject group) {
        JSONArray a = group.optJSONArray("plugins");
        if (a == null) {
            a = new JSONArray();
            try { group.put("plugins", a); } catch (Throwable ignored) {}
        }
        return a;
    }

    public static boolean isEnabled(List<String> enabled, String id) {
        return enabled.contains(id);
    }

    /** 修复：去掉无效 id / 重复引用，把未分配的插件补到根级。 */
    public static void normalize(JSONObject cfg, String[] pluginIds) {
        Set<String> valid = new LinkedHashSet<String>(Arrays.asList(pluginIds));

        JSONArray groups = groups(cfg);
        Set<String> gids = new HashSet<String>();
        for (int i = groups.length() - 1; i >= 0; i--) {
            JSONObject g = groups.optJSONObject(i);
            if (g == null) { groups.remove(i); continue; }
            String gid = g.optString("id", "");
            if (gid.isEmpty() || !gids.add(gid)) groups.remove(i);
        }

        Set<String> seen = new HashSet<String>();
        for (int gi = 0; gi < groups.length(); gi++) {
            JSONObject g = groups.optJSONObject(gi);
            JSONArray ps = groupPlugins(g);
            for (int i = ps.length() - 1; i >= 0; i--) {
                String id = ps.optString(i, "");
                if (!valid.contains(id) || seen.contains(id)) ps.remove(i);
                else seen.add(id);
            }
        }

        JSONArray root = root(cfg);
        Set<String> usedGroups = new HashSet<String>();
        for (int i = root.length() - 1; i >= 0; i--) {
            String e = root.optString(i, "");
            if (e.startsWith("p:")) {
                String id = e.substring(2);
                if (!valid.contains(id) || seen.contains(id)) root.remove(i);
                else seen.add(id);
            } else if (e.startsWith("g:")) {
                String gid = e.substring(2);
                if (!gids.contains(gid) || !usedGroups.add(gid)) root.remove(i);
            } else {
                root.remove(i);
            }
        }
        for (String gid : gids) {
            if (!usedGroups.contains(gid)) root.put("g:" + gid);
        }
        for (String id : valid) {
            if (!seen.contains(id)) root.put("p:" + id);
        }
        // enabled 只保留有效 id
        List<String> en = enabled(cfg);
        List<String> en2 = new ArrayList<String>();
        for (String s : en) if (valid.contains(s) && !en2.contains(s)) en2.add(s);
        setEnabled(cfg, en2);
    }

    public static String newGroupId() {
        return "g" + Long.toHexString(System.currentTimeMillis());
    }
}