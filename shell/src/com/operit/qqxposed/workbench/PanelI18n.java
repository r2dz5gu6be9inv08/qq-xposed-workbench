package com.operit.qqxposed.workbench;

import android.content.Context;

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

    // ------------------------------------------------------------ QQ 表情码表解码

    /** [em]e<code>[/em] → 值。码表打包在 res/raw/emoji_codes.txt（QQNT 表情库 + QQ 系统表情定义）。 */
    private static java.util.HashMap<String, String> emojiTable;
    private static java.util.regex.Pattern emojiPat;

    private static synchronized void ensureEmojiTable(Context c) {
        if (emojiTable != null) return;
        java.util.HashMap<String, String> m = new java.util.HashMap<String, String>();
        java.io.InputStream in = null;
        try {
            in = c.getResources().openRawResource(R.raw.emoji_codes);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            String all = new String(bo.toByteArray(), "UTF-8");
            for (String line : all.split("\n")) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                m.put(line.substring(0, eq), line.substring(eq + 1));
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
        if (emojiPat == null) emojiPat = java.util.regex.Pattern.compile("\\[em\\]e(\\d+)\\[/em\\]");
        emojiTable = m;
    }

    /** QQ空间「200000+Unicode 码点」家族（如 e328552 → 😨）按码点直出。 */
    private static String emojiByCodepoint(String code) {
        try {
            long n = Long.parseLong(code);
            if (n < 200000 || n > 0x10FFFFL + 200000L) return null;
            int cp = (int) (n - 200000);
            boolean ok = (cp >= 0x1F000 && cp <= 0x1FAFF)
                    || (cp >= 0x2600 && cp <= 0x27BF)
                    || (cp >= 0x2B00 && cp <= 0x2BFF)
                    || (cp >= 0x2300 && cp <= 0x23FF)
                    || (cp >= 0x2190 && cp <= 0x21FF);
            if (!ok || !Character.isValidCodePoint(cp)) return null;
            return new String(Character.toChars(cp));
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 把所有 [em]e123[/em] 换成 emoji（无 emoji 版则换 [名字]；完全不认识的换 [表情]）。 */
    public static String decodeEmoji(Context c, String s) {
        if (s == null || s.indexOf("[em]") < 0) return s;
        ensureEmojiTable(c);
        try {
            java.util.regex.Matcher mm = emojiPat.matcher(s);
            StringBuffer sb = new StringBuffer();
            while (mm.find()) {
                String code = mm.group(1);
                String rep = emojiTable.get(code);
                if (rep == null) rep = emojiByCodepoint(code);
                if (rep == null) rep = "[表情]";
                mm.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(rep));
            }
            mm.appendTail(sb);
            return sb.toString();
        } catch (Throwable t) {
            return s;
        }
    }

    /** 递归就地把 JSON 里的字符串做表情解码（JSONObject / JSONArray 都认）。 */
    public static void decodeEmojiIn(Context c, Object node) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = o.opt(k);
                if (v instanceof String) {
                    String s = (String) v;
                    if (s.indexOf("[em]") >= 0) {
                        try { o.put(k, decodeEmoji(c, s)); } catch (Throwable ignored) {}
                    }
                } else if (v != null) {
                    decodeEmojiIn(c, v);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                Object v = a.opt(i);
                if (v instanceof String) {
                    String s = (String) v;
                    if (s.indexOf("[em]") >= 0) {
                        try { a.put(i, decodeEmoji(c, s)); } catch (Throwable ignored) {}
                    }
                } else if (v != null) {
                    decodeEmojiIn(c, v);
                }
            }
        }
    }
}
