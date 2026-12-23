package com.operit.qqxposed.workbench;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * 运行时主题着色：把 XML 里写死的配色角色（primary / container / hero ...）映射到当前 seed 生成的调色板。
 * 依赖「基础色值 → 角色」查表，所以只对未着色过的 View 树调用一次（inflate 后立即调用）。
 */
public final class ThemeTint {

    private ThemeTint() {}

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density);
    }

    public static void apply(View root, ThemeManager.Palette p) {
        if (root == null || p == null) return;
        applyOne(root, p);
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) apply(g.getChildAt(i), p);
        }
    }

    public static void tintDialog(android.app.Dialog d, Context c) {
        if (d == null || d.getWindow() == null || c == null) return;
        apply(d.getWindow().getDecorView(), ThemeManager.palette(c));
    }

    private static void applyOne(View v, ThemeManager.Palette p) {
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            Integer m = map(t.getCurrentTextColor(), p);
            if (m != null) t.setTextColor(m);
            ColorStateList hint = t.getHintTextColors();
            if (hint != null) {
                Integer hm = map(hint.getDefaultColor(), p);
                if (hm != null) t.setHintTextColor(hm);
            }
        }
        if (v instanceof ImageView) {
            ImageView iv = (ImageView) v;
            ColorStateList tint = iv.getImageTintList();
            if (tint != null) {
                Integer m = map(tint.getDefaultColor(), p);
                if (m != null) iv.setImageTintList(ColorStateList.valueOf(m));
            }
        }
        Drawable bg = v.getBackground();
        if (bg != null) recolor(bg, p);
    }

    private static void recolor(Drawable d, ThemeManager.Palette p) {
        if (d == null) return;
        if (d instanceof RippleDrawable) {
            RippleDrawable r = (RippleDrawable) d;
            try { r.setColor(ColorStateList.valueOf(p.ripple)); } catch (Throwable ignored) {}
            for (int i = 0; i < r.getNumberOfLayers(); i++) {
                Drawable layer = r.getDrawable(i);
                if (layer != null) recolor(layer, p);
            }
            return;
        }
        if (d instanceof LayerDrawable) {
            LayerDrawable l = (LayerDrawable) d;
            for (int i = 0; i < l.getNumberOfLayers(); i++) {
                Drawable layer = l.getDrawable(i);
                if (layer != null) recolor(layer, p);
            }
            return;
        }
        if (d instanceof GradientDrawable) {
            GradientDrawable g = (GradientDrawable) d;
            try {
                int[] cs = g.getColors();
                if (cs != null) {
                    boolean changed = false;
                    for (int i = 0; i < cs.length; i++) {
                        Integer m = map(cs[i], p);
                        if (m != null) { cs[i] = m; changed = true; }
                    }
                    if (changed) g.setColors(cs);
                }
            } catch (Throwable ignored) {}
            try {
                ColorStateList csl = g.getColor();
                if (csl != null) {
                    Integer m = map(csl.getDefaultColor(), p);
                    if (m != null) g.setColor(m);
                }
            } catch (Throwable ignored) {}
            return;
        }
        if (d instanceof ColorDrawable) {
            ColorDrawable cd = (ColorDrawable) d;
            Integer m = map(cd.getColor(), p);
            if (m != null) cd.setColor(m);
        }
    }

    /** 基础色值 → 调色板角色；不认识的返回 null。 */
    static Integer map(int c, ThemeManager.Palette p) {
        if (p.dark) {
            if (c == 0xFFA8C7FA) return p.primary;
            if (c == 0xFF062E6F) return p.onPrimary;
            if (c == 0xFF284777) return p.primaryContainer;
            if (c == 0xFFD7E3FF) return p.onPrimaryContainer;
            if (c == 0xFF3C4758) return p.secondaryContainer;
            if (c == 0xFFD8E3F8) return p.onSecondaryContainer;
            if (c == 0xFF17293E) return p.heroStart;
            if (c == 0xFF1B344F) return p.heroEnd;
            if (c == (int) 0xFF33A8C7FAL) return p.ripple;
        } else {
            if (c == 0xFF0B57D0) return p.primary;
            if (c == 0xFFFFFFFF) return p.onPrimary;
            if (c == 0xFFD3E3FD) return p.primaryContainer;
            if (c == 0xFF041E49) return p.onPrimaryContainer;
            if (c == 0xFFD8E3F8) return p.secondaryContainer;
            if (c == 0xFF111C2B) return p.onSecondaryContainer;
            if (c == 0xFFE4EDFE) return p.heroStart;
            if (c == 0xFFC9DCFB) return p.heroEnd;
            if (c == 0x1F0B57D0) return p.ripple;
        }
        return null;
    }

    // ------------------------------------------------------------ 构造型 drawable

    /** 插件行底色：主题色浅容器 + 1dp 主题色描边（边界清晰）+ ripple。 */
    public static Drawable rowBackground(Context c, ThemeManager.Palette p) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, 16));
        g.setColor(p.rowPluginBg);
        g.setStroke(Math.max(1, dp(c, 1)), p.rowPluginOutline);
        return new RippleDrawable(ColorStateList.valueOf(p.ripple), g, null);
    }

    /** 主题色实心胶囊（插件按钮等）。 */
    public static Drawable pillRipple(Context c, ThemeManager.Palette p) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, 100));
        g.setColor(p.primary);
        return new RippleDrawable(ColorStateList.valueOf(p.ripple), g, null);
    }

    /** 圆形实心头像底。 */
    public static Drawable ovalFilled(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /** 多选按钮的圆环（内缩 6dp，1.5dp 主题色描边）。 */
    public static Drawable selectRing(Context c, ThemeManager.Palette p) {
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(Math.max(1, dp(c, 2)), p.primary);
        return new InsetDrawable(ring, dp(c, 6));
    }

    /** 插件动作按钮：主题色实心 + 白/黑文字（按对比度自动选）。 */
    public static void primaryButton(TextView btn, ThemeManager.Palette p) {
        Context c = btn.getContext();
        btn.setBackground(pillRipple(c, p));
        btn.setTextColor(p.onPrimary);
    }

    /** 输入框背景（focused 时主题色描边）。 */
    public static Drawable fieldBackground(Context c, ThemeManager.Palette p) {
        int radius = dp(c, 16);
        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.RECTANGLE);
        normal.setCornerRadius(radius);
        normal.setColor(c.getResources().getColor(R.color.surface));
        normal.setStroke(Math.max(1, dp(c, 1)), c.getResources().getColor(R.color.outlineVariant));

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(radius);
        focused.setColor(c.getResources().getColor(R.color.surface));
        focused.setStroke(Math.max(1, dp(c, 2)), p.primary);

        android.graphics.drawable.StateListDrawable sl = new android.graphics.drawable.StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_focused}, focused);
        sl.addState(new int[]{}, normal);
        return sl;
    }

    /** 8dp 圆角 chip 底（选中=主题色，未选中=主题色浅容器）。 */
    public static Drawable chip(Context c, ThemeManager.Palette p, boolean selected) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, 8));
        g.setColor(selected ? p.primary : p.secondaryContainer);
        return new RippleDrawable(ColorStateList.valueOf(p.ripple), g, null);
    }

    /** 圆形触控 ripple（透明底）。 */
    public static Drawable touchBg(ThemeManager.Palette p) {
        return new RippleDrawable(ColorStateList.valueOf(p.ripple),
                new ColorDrawable(Color.TRANSPARENT), null);
    }

    /** 头像：主题色圆底 + 反色图标。 */
    public static void avatar(ImageView iv, int iconRes, ThemeManager.Palette p) {
        Context c = iv.getContext();
        int pad = dp(c, 9);
        iv.setPadding(pad, pad, pad, pad);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(p.onPrimary));
        iv.setBackground(ovalFilled(p.primary));
    }
}