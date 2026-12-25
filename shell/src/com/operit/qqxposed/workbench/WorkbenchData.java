package com.operit.qqxposed.workbench;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工作台配置（config.json）：
 *   enabled: ["pluginId", ...]
 *   names:   {"pluginId": "自定义名称"}
 *   groups:  [{"id":"g_x", "name":"分组名", "items":["p:pluginId","g:子组id",...]}]  组内有序（可嵌套分组）
 *   root:    ["p:pluginId", "g:groupId", ...]  根级顺序
 *   旧数据分组里只有 "plugins":["pluginId"] → groupItems() 会迁移成 items。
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

    /** 组内的有序条目（"p:id" / "g:gid" 混合，可嵌套）。旧数据只有 plugins → 迁移成 items。 */
    public static JSONArray groupItems(JSONObject group) {
        JSONArray items = group.optJSONArray("items");
        if (items == null) {
            items = new JSONArray();
            JSONArray ps = group.optJSONArray("plugins");
            if (ps != null) {
                for (int i = 0; i < ps.length(); i++) {
                    String id = ps.optString(i, "");
                    if (!id.isEmpty()) items.put("p:" + id);
                }
            }
            try { group.put("items", items); group.remove("plugins"); } catch (Throwable ignored) {}
        }
        return items;
    }

    /** 分组里直接挂的插件 id（不含子分组，不递归）。 */
    public static List<String> groupPluginIds(JSONObject group) {
        List<String> out = new ArrayList<String>();
        JSONArray items = groupItems(group);
        for (int i = 0; i < items.length(); i++) {
            String e = items.optString(i, "");
            if (e.startsWith("p:")) {
                String id = e.substring(2);
                if (!id.isEmpty() && !out.contains(id)) out.add(id);
            }
        }
        return out;
    }

    /** 找到 gid 所在的容器 items（root 或某个分组的 items）；返回 null 表示没被任何容器引用。 */
    public static JSONArray parentItemsOf(JSONObject cfg, String gid) {
        JSONArray root = root(cfg);
        for (int i = 0; i < root.length(); i++) {
            if (("g:" + gid).equals(root.optString(i, ""))) return root;
        }
        JSONArray groups = groups(cfg);
        for (int gi = 0; gi < groups.length(); gi++) {
            JSONObject g = groups.optJSONObject(gi);
            if (g == null) continue;
            JSONArray its = groupItems(g);
            for (int i = 0; i < its.length(); i++) {
                if (("g:" + gid).equals(its.optString(i, ""))) return its;
            }
        }
        return null;
    }

    /** gid 是否是 ancestorGid 本身或其子孙（防环：不能把分组移进自己的子树）。 */
    public static boolean isSelfOrDescendant(JSONObject cfg, String candidateGid, String ancestorGid) {
        if (candidateGid == null || ancestorGid == null) return false;
        if (candidateGid.equals(ancestorGid)) return true;
        JSONObject anc = findGroup(groups(cfg), ancestorGid);
        if (anc == null) return false;
        return containsGroupDeep(cfg, groupItems(anc), candidateGid, new HashSet<String>());
    }

    private static boolean containsGroupDeep(JSONObject cfg, JSONArray items, String target, Set<String> seen) {
        for (int i = 0; i < items.length(); i++) {
            String e = items.optString(i, "");
            if (!e.startsWith("g:")) continue;
            String cg = e.substring(2);
            if (cg.equals(target)) return true;
            if (!seen.add(cg)) continue;
            JSONObject g = findGroup(groups(cfg), cg);
            if (g != null && containsGroupDeep(cfg, groupItems(g), target, seen)) return true;
        }
        return false;
    }

    public static boolean isEnabled(List<String> enabled, String id) {
        return enabled.contains(id);
    }

    /**
     * 修复（支持嵌套分组）：
     *  - 去掉无效 / 重复 id；每个插件全局只出现一次；每个分组全局只被引用一次（根或某个分组）；
     *  - 自引用 / 互为祖先（环）直接断开；
     *  - 没被任何容器引用的分组（孤儿）挂回根级；
     *  - 没被分配的插件补到根级；enabled 只保留有效 id。
     */
    public static void normalize(JSONObject cfg, String[] pluginIds) {
        Set<String> valid = new LinkedHashSet<String>(Arrays.asList(pluginIds));

        JSONArray groups = groups(cfg);
        Map<String, JSONObject> gmap = new LinkedHashMap<String, JSONObject>();
        for (int i = groups.length() - 1; i >= 0; i--) {
            JSONObject g = groups.optJSONObject(i);
            if (g == null) { groups.remove(i); continue; }
            String gid = g.optString("id", "");
            if (gid.isEmpty() || gmap.containsKey(gid)) { groups.remove(i); continue; }
            gmap.put(gid, g);
        }
        for (JSONObject g : gmap.values()) groupItems(g); // 旧 plugins → items

        Set<String> seenP = new HashSet<String>();
        Set<String> placedG = new HashSet<String>();
        Set<String> stack = new HashSet<String>();

        JSONArray root = root(cfg);
        normalizeItems(root, gmap, valid, seenP, placedG, stack);

        // 孤儿分组挂回根级，避免丢失
        for (String gid : gmap.keySet()) {
            if (placedG.contains(gid)) continue;
            placedG.add(gid);
            stack.add(gid);
            normalizeItems(groupItems(gmap.get(gid)), gmap, valid, seenP, placedG, stack);
            stack.remove(gid);
            root.put("g:" + gid);
        }
        // 未分配的插件补到根级
        for (String id : valid) {
            if (seenP.add(id)) root.put("p:" + id);
        }
        // enabled 只保留有效 id
        List<String> en = enabled(cfg);
        List<String> en2 = new ArrayList<String>();
        for (String s : en) if (valid.contains(s) && !en2.contains(s)) en2.add(s);
        setEnabled(cfg, en2);
    }

    private static void normalizeItems(JSONArray items, Map<String, JSONObject> gmap,
                                       Set<String> valid, Set<String> seenP,
                                       Set<String> placedG, Set<String> stack) {
        for (int i = items.length() - 1; i >= 0; i--) {
            String e = items.optString(i, "");
            if (e.startsWith("p:")) {
                String id = e.substring(2);
                if (!valid.contains(id) || !seenP.add(id)) items.remove(i);
            } else if (e.startsWith("g:")) {
                String gid = e.substring(2);
                if (!gmap.containsKey(gid) || placedG.contains(gid) || stack.contains(gid)) {
                    items.remove(i); // 未知 / 重复引用 / 环
                } else {
                    placedG.add(gid);
                    stack.add(gid);
                    normalizeItems(groupItems(gmap.get(gid)), gmap, valid, seenP, placedG, stack);
                    stack.remove(gid);
                }
            } else {
                items.remove(i);
            }
        }
    }

    public static String newGroupId() {
        return "g" + Long.toHexString(System.currentTimeMillis());
    }
}