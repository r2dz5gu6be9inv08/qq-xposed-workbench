package com.operit.qqxposed.workbench;

import java.util.ArrayList;
import java.util.List;

/**
 * 插件声明的 QQ 版本区间表达式（manifest meta-data `qxw-target-versions`）。
 *
 * 支持写法（逗号 / 分号 / 空白分隔多条，任意一条命中即视为支持）：
 *   9.3.95           精确
 *   9.3.90~9.4.0     闭区间（~ ～ - — 均可当区间符）
 *   >=9.3.95         只有下界（也支持 >9.3.95）
 *   <=9.4.0          只有上界（也支持 <9.4.0）
 *   9.3.95+          下界简写 = >=9.3.95
 *   =9.3.95          精确（显式写法）
 *
 * 版本号逐段数字比较（9.3.9 < 9.3.95），缺段按 0 补（9.3 == 9.3.0）；
 * 非数字段退化成字符串比较（9.3.95.beta）。忽略 "v" 前缀与全角数字。
 * 解析不出规则的 token 被忽略；整条表达式为空或无效 → matches() 恒为 false。
 */
public final class VersionRule {

    private interface Rule {
        boolean hit(String version);
    }

    private static final class Exact implements Rule {
        final String v;

        Exact(String v) { this.v = v; }

        @Override public boolean hit(String version) { return compare(version, v) == 0; }
    }

    private static final class Bound implements Rule {
        final String v;
        final boolean lower;      // true = 下界，false = 上界
        final boolean inclusive;

        Bound(String v, boolean lower, boolean inclusive) {
            this.v = v;
            this.lower = lower;
            this.inclusive = inclusive;
        }

        @Override public boolean hit(String version) {
            int c = compare(version, v);
            if (lower) return inclusive ? c >= 0 : c > 0;
            return inclusive ? c <= 0 : c < 0;
        }
    }

    private static final class Span implements Rule {
        final String lo, hi;

        Span(String lo, String hi) { this.lo = lo; this.hi = hi; }

        @Override public boolean hit(String version) {
            return compare(version, lo) >= 0 && compare(version, hi) <= 0;
        }
    }

    private final String raw;
    private final List<Rule> rules;

    private VersionRule(String raw, List<Rule> rules) {
        this.raw = raw;
        this.rules = rules;
    }

    public String raw() { return raw; }

    public boolean isEmpty() { return rules.isEmpty(); }

    /** 解析表达式；空串 / 写错返回空规则（→ 永不匹配 → 壳显示「未验证」）。 */
    public static VersionRule parse(String expr) {
        List<Rule> out = new ArrayList<Rule>();
        String raw = expr == null ? "" : expr.trim();
        if (!raw.isEmpty()) {
            String[] tokens = raw.split("[,，;；\\s]+");
            for (String token : tokens) {
                Rule r = parseOne(token);
                if (r != null) out.add(r);
            }
        }
        return new VersionRule(raw, out);
    }

    public boolean matches(String version) {
        if (rules.isEmpty()) return false;
        String v = norm(version);
        if (v.isEmpty()) return false;
        for (Rule r : rules) {
            try {
                if (r.hit(v)) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    // ------------------------------------------------------------ 解析

    private static Rule parseOne(String token) {
        String t = norm(token);
        if (t.isEmpty()) return null;
        if (t.startsWith(">=")) return bound(rest(t, 2), true, true);
        if (t.startsWith("<=")) return bound(rest(t, 2), false, true);
        if (t.startsWith(">")) return bound(rest(t, 1), true, false);
        if (t.startsWith("<")) return bound(rest(t, 1), false, false);
        if (t.startsWith("=")) {
            String v = rest(t, 1);
            return v.isEmpty() ? null : new Exact(v);
        }
        if (t.endsWith("+")) {
            String v = t.substring(0, t.length() - 1);
            return v.isEmpty() ? null : new Bound(v, true, true);
        }
        int sep = rangeSep(t);
        if (sep > 0 && sep < t.length() - 1) {
            String lo = t.substring(0, sep).trim();
            String hi = t.substring(sep + 1).trim();
            if (lo.isEmpty() || hi.isEmpty()) return null;
            return new Span(lo, hi);
        }
        return new Exact(t);
    }

    private static Rule bound(String v, boolean lower, boolean inclusive) {
        String t = v == null ? "" : v.trim();
        if (t.isEmpty()) return null;
        return new Bound(t, lower, inclusive);
    }

    private static String rest(String t, int cut) {
        return t.length() <= cut ? "" : t.substring(cut).trim();
    }

    private static int rangeSep(String t) {
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '~' || c == '～' || c == '-' || c == '—' || c == '–') return i;
        }
        return -1;
    }

    // ------------------------------------------------------------ 版本比较

    /** 归一化：全角数字转半角、去首尾空白、去 "v" 前缀。 */
    static String norm(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '０' && c <= '９') c = (char) ('0' + (c - '０'));
            sb.append(c);
        }
        String t = sb.toString().trim();
        while (t.startsWith("v") || t.startsWith("V")) t = t.substring(1);
        return t.trim();
    }

    /** 逐段比较：数字段按数值，非数字段按字典序，缺段补 0。 */
    static int compare(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            String p = i < x.length ? x[i] : "0";
            String q = i < y.length ? y[i] : "0";
            long pi = num(p);
            long qi = num(q);
            if (pi >= 0 && qi >= 0) {
                if (pi != qi) return pi < qi ? -1 : 1;
            } else {
                int c = p.compareTo(q);
                if (c != 0) return c < 0 ? -1 : 1;
            }
        }
        return 0;
    }

    private static long num(String s) {
        if (s == null || s.isEmpty()) return -1;
        try {
            return Long.parseLong(s);
        } catch (Throwable t) {
            return -1;
        }
    }
}
