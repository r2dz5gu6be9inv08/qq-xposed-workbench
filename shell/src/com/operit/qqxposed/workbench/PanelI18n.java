package com.operit.qqxposed.workbench;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * 插件面板（qxw-panel.json）本地化解析。
 *
 * 字段值两种写法都支持：
 *   1. 纯字符串 —— 旧写法，任何语言都显示这一份；
 *   2. 语言表对象 —— {"zh":"防撤回","en":"Anti-recall","ja":"撤回防止"}，按当前语言取值。
 *
 * 取值顺序：完整 locale（zh-TW）→ 语言（zh）→ 语言-地区（zh-CN）→ en → 表内第一个非空值 → def。
 * 当前语言由 ThemeManager.wrap() 写入 Locale.getDefault()（attachBaseContext 阶段即生效）。
 */
public final class PanelI18n {

    private PanelI18n() {}

    /** 取 obj[key] 的本地化文本；缺失或为空返回 def。 */
    public static String pick(JSONObject obj, String key, String def) {
        if (obj == null) return def;
        return resolve(obj.opt(key), def);
    }

    public static String resolve(Object value, String def) {
        if (value == null || value == JSONObject.NULL) return def;
        if (value instanceof String) {
            String s = (String) value;
            return s.isEmpty() ? def : s;
        }
        if (!(value instanceof JSONObject)) return String.valueOf(value);
        JSONObject map = (JSONObject) value;
        if (map.length() == 0) return def;

        Locale loc = Locale.getDefault();
        String hit = lookup(map, loc.toLanguageTag());
        if (hit == null) hit = lookup(map, loc.getLanguage());
        if (hit == null && loc.getCountry() != null && !loc.getCountry().isEmpty()) {
            hit = lookup(map, loc.getLanguage() + "-" + loc.getCountry());
        }
        if (hit == null) hit = lookup(map, "en");
        if (hit != null) return hit;

        Iterator<String> it = map.keys();
        while (it.hasNext()) {
            String v = map.optString(it.next(), "");
            if (!v.isEmpty()) return v;
        }
        return def;
    }

    private static String lookup(JSONObject map, String tag) {
        if (tag == null || tag.isEmpty()) return null;
        String want = norm(tag);
        Iterator<String> it = map.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (norm(k).equals(want)) {
                String v = map.optString(k, "");
                if (!v.isEmpty()) return v;
            }
        }
        return null;
    }

    private static String norm(String tag) {
        String t = tag.replace('_', '-').toLowerCase(Locale.ROOT);
        // 印尼语旧 Java 语言码 in → 语言表里的 id
        if (t.equals("in")) return "id";
        if (t.startsWith("in-")) return "id" + t.substring(2);
        return t;
    }

    // ------------------------------------------------------------ options 解析

    /**
     * options 数组：元素可以是字符串（值=显示名），也可以是
     * {"value":"增量","label":{"zh":"增量","en":"Incremental"}}（值写 prefs，label 只用于显示）。
     */
    public static void parseOptions(JSONArray opts, List<String> values, List<String> labels) {
        if (opts == null) return;
        for (int i = 0; i < opts.length(); i++) {
            Object o = opts.opt(i);
            if (o instanceof JSONObject) {
                JSONObject oo = (JSONObject) o;
                String v = oo.optString("value", "");
                String l = pick(oo, "label", v);
                if (v.isEmpty()) v = l;
                if (v.isEmpty()) continue;
                values.add(v);
                labels.add(l);
            } else {
                String s = o == null ? "" : String.valueOf(o);
                if (s.isEmpty()) continue;
                values.add(s);
                labels.add(s);
            }
        }
    }

    /** 按存储值找显示名；找不到就原样返回。 */
    public static String labelOf(String value, List<String> values, List<String> labels) {
        if (value == null) return "";
        for (int i = 0; i < values.size(); i++) {
            if (value.equals(values.get(i))) {
                return i < labels.size() ? labels.get(i) : value;
            }
        }
        return value;
    }
}
