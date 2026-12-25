package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 插件配置面板：居中弹窗 + 背景变暗，按插件 assets/qxw-panel.json 声明渲染控件。 */
public final class PluginPanelDialog {

    private PluginPanelDialog() {}

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density);
    }

    private static TextView tv(Activity a, String text, float sizeSp, int colorRes) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setTextColor(a.getResources().getColor(colorRes));
        return t;
    }

    /** 触发插件动作：停用时拦下，1.5 秒内防连点。 */
    static void trigger(final View v, SharedPreferences p, String id, String key) {
        Context c = v.getContext();
        if (!WorkbenchData.enabled(WorkbenchData.cfg(c)).contains(id)) {
            Toast.makeText(c, R.string.plugin_disabled_toast, Toast.LENGTH_SHORT).show();
            return;
        }
        p.edit().putString("_act_" + key, String.valueOf(System.currentTimeMillis())).apply();
        Toast.makeText(c, R.string.plugin_sent_toast, Toast.LENGTH_SHORT).show();
        v.setEnabled(false);
        v.setAlpha(0.5f);
        v.postDelayed(() -> { v.setEnabled(true); v.setAlpha(1f); }, 1500L);
    }

    public static void show(final Activity act, final String id, final Runnable onChanged) {
        JSONObject schema = null;
        String schemaStr = PluginStore.readPanelSchema(act, id);
        if (schemaStr != null) {
            try { schema = new JSONObject(schemaStr); } catch (Throwable ignored) {}
        }
        PluginStore.Meta meta = PluginStore.meta(act, id);
        JSONObject cfg = WorkbenchData.cfg(act);
        String name = WorkbenchData.customName(cfg, id);
        if (name == null || name.isEmpty()) {
            name = (meta != null && meta.label != null && !meta.label.isEmpty())
                    ? meta.label : id;
        }
        final String pluginName = name;
        final SharedPreferences p = SharePrefs.of(act, "plugin_" + id);
        final ThemeManager.Palette pal = ThemeManager.palette(act);

        final Dialog dialog = new Dialog(act);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        root.setPadding(dp(act, 24), dp(act, 20), dp(act, 24), dp(act, 20));

        // 标题行：标题 + 右上关闭（✕）
        LinearLayout titleRow = new LinearLayout(act);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = tv(act, pluginName, 22, R.color.txt);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        titleRow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView closeBtn = new ImageView(act);
        closeBtn.setImageResource(R.drawable.ic_close_24);
        closeBtn.setContentDescription(act.getString(R.string.act_close));
        closeBtn.setPadding(dp(act, 8), dp(act, 8), dp(act, 8), dp(act, 8));
        closeBtn.setColorFilter(pal.primary);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(act, 40), dp(act, 40));
        clp.leftMargin = dp(act, 8);
        closeBtn.setBackground(ThemeTint.touchBg(pal));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        titleRow.addView(closeBtn, clp);
        root.addView(titleRow);

        String subText = (meta != null && meta.api != null)
                ? act.getString(R.string.panel_subtitle, id, meta.api) : id;
        TextView sub = tv(act, subText, 12, R.color.sub);
        sub.setPadding(0, dp(act, 2), 0, 0);
        root.addView(sub);
        View divider = new View(act);
        divider.setBackgroundColor(act.getResources().getColor(R.color.line));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 1));
        dlp.topMargin = dp(act, 14);
        dlp.bottomMargin = dp(act, 4);
        root.addView(divider, dlp);

        // 插件的控件（schema）
        JSONArray items = schema != null ? schema.optJSONArray("items") : null;
        if (items == null || items.length() == 0) {
            TextView none = tv(act, act.getString(R.string.panel_no_config), 12, R.color.sub);
            none.setPadding(0, dp(act, 14), 0, dp(act, 4));
            root.addView(none);
        } else {
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                addItem(act, root, p, it, dialog, id, pal);
            }
        }

        ScrollView sv = new ScrollView(act);
        sv.addView(root);
        dialog.setContentView(sv);
        ThemeTint.apply(sv, pal);
        // 面板里改过的值要同步回列表行
        dialog.setOnDismissListener(d -> { if (onChanged != null) onChanged.run(); });
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.55f);
            WindowManager.LayoutParams lp = w.getAttributes();
            DisplayMetrics dm = act.getResources().getDisplayMetrics();
            lp.width = (int) (dm.widthPixels * 0.90f);
            lp.height = (int) (dm.heightPixels * 0.80f);
            lp.gravity = Gravity.CENTER;
            w.setAttributes(lp);
        }
    }

    private static android.graphics.drawable.Drawable roundBg(Activity a, int fill, int stroke) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(a, 18));
        g.setColor(fill);
        if (stroke != 0) g.setStroke(Math.max(1, dp(a, 1)), stroke);
        return g;
    }

    /** 统一配置卡片：圆角 + 细描边 + 内边距。 */
    private static LinearLayout card(Activity a) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundBg(a,
                a.getResources().getColor(R.color.surfaceContainerLow),
                a.getResources().getColor(R.color.outlineVariant)));
        c.setPadding(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 12));
        return c;
    }

    private static LinearLayout.LayoutParams cardLp(Activity a) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, 10);
        return lp;
    }

    private static android.graphics.Typeface medium() {
        return android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL);
    }

    private static void addItem(final Activity act, LinearLayout root,
                                final SharedPreferences p, final JSONObject it,
                                final Dialog dialog, final String id,
                                final ThemeManager.Palette pal) {
        String type = it.optString("type", "text");
        String key = it.optString("key", "");
        String label = it.optString("label", key);

        if ("switch".equals(type)) {
            LinearLayout box = card(act);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout texts = new LinearLayout(act);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView lab = tv(act, label, 15, R.color.txt);
            lab.setTypeface(medium());
            texts.addView(lab);
            String desc = it.optString("desc", "");
            if (!desc.isEmpty()) {
                TextView d = tv(act, desc, 12, R.color.sub);
                d.setPadding(0, dp(act, 3), 0, 0);
                d.setLineSpacing(dp(act, 2), 1f);
                texts.addView(d);
            }
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final QSwitch sw = new QSwitch(act);
            boolean def = it.optBoolean("default", false);
            boolean val = "true".equals(p.getString(key, def ? "true" : "false"));
            sw.setChecked(val, false);
            sw.setOnCheckedChangeListener(new QSwitch.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(QSwitch v, boolean isChecked) {
                    p.edit().putString(key, isChecked ? "true" : "false").apply();
                }
            });
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            swLp.leftMargin = dp(act, 12);
            row.addView(sw, swLp);
            box.addView(row);
            root.addView(box, cardLp(act));
            return;
        }

        if ("slider".equals(type) || "progress".equals(type)) {
            final int min = it.optInt("min", 0);
            int max = it.optInt("max", 100);
            int step = Math.max(1, it.optInt("step", 1));
            final String unit = it.optString("unit", "");
            int def = it.optInt("default", min);

            LinearLayout col = card(act);

            LinearLayout labRow = new LinearLayout(act);
            labRow.setOrientation(LinearLayout.HORIZONTAL);
            labRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView lab = tv(act, label, 15, R.color.txt);
            lab.setTypeface(medium());
            labRow.addView(lab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView valView = tv(act, "", 14, R.color.primary);
            valView.setTextColor(pal.primary);
            valView.setTypeface(medium());
            labRow.addView(valView);
            col.addView(labRow);

            final SeekBar sb = new SeekBar(act);
            final int steps = Math.max(1, (max - min) / step);
            sb.setMax(steps);
            int cur = def;
            try { cur = Integer.parseInt(p.getString(key, String.valueOf(def))); } catch (Throwable ignored) {}
            if (cur < min) cur = min;
            if (cur > max) cur = max;
            int prog = (cur - min) / step;
            sb.setProgress(prog);
            valView.setText(cur + (unit.isEmpty() ? "" : " " + unit));
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                    int v = min + progress * Math.max(1, it.optInt("step", 1));
                    valView.setText(v + (unit.isEmpty() ? "" : " " + unit));
                }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {
                    int step2 = Math.max(1, it.optInt("step", 1));
                    int v = min + s.getProgress() * step2;
                    p.edit().putString(key, String.valueOf(v)).apply();
                }
            });
            col.addView(sb);
            root.addView(col, cardLp(act));
            return;
        }

        if ("options".equals(type)) {
            final JSONArray opts = it.optJSONArray("options");
            final List<String> list = new ArrayList<String>();
            if (opts != null) for (int i = 0; i < opts.length(); i++) list.add(opts.optString(i));
            final String def = it.optString("default", list.isEmpty() ? "" : list.get(0));

            LinearLayout box = card(act);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            box.setClickable(true);
            box.setFocusable(true);
            TextView lab = tv(act, label, 15, R.color.txt);
            lab.setTypeface(medium());
            row.addView(lab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView valView = tv(act, p.getString(key, def), 14, R.color.primary);
            valView.setTextColor(pal.primary);
            valView.setTypeface(medium());
            row.addView(valView);
            box.addView(row);
            box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    final String cur = p.getString(key, def);
                    int idx = list.indexOf(cur);
                    if (idx < 0) idx = 0;
                    AlertDialog dlg = new AlertDialog.Builder(act)
                            .setTitle(label)
                            .setSingleChoiceItems(list.toArray(new String[0]), idx,
                                    new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int which) {
                                            p.edit().putString(key, list.get(which)).apply();
                                            valView.setText(list.get(which));
                                            d.dismiss();
                                        }
                                    })
                            .show();
                    ThemeTint.tintDialog(dlg, act);
                }
            });
            root.addView(box, cardLp(act));
            return;
        }

        if ("button".equals(type)) {
            TextView btn = tv(act, label, 14, R.color.onPrimary);
            btn.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            btn.setPadding(dp(act, 16), 0, dp(act, 16), 0);
            btn.setGravity(Gravity.CENTER);
            ThemeTint.primaryButton(btn, pal);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 48));
            lp.topMargin = dp(act, 12);
            lp.bottomMargin = dp(act, 4);
            btn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    PluginPanelDialog.trigger(v, p, id, key);
                }
            });
            root.addView(btn, lp);
            return;
        }

        if ("data".equals(type)) {
            addData(act, root, label, key, it, dialog);
            return;
        }

        if ("placeholders".equals(type)) {
            JSONArray arr = it.optJSONArray("items");
            LinearLayout col = card(act);
            TextView lab = tv(act, label, 15, R.color.txt);
            lab.setTypeface(medium());
            col.addView(lab);
            SpannableStringBuilder sb = new SpannableStringBuilder();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    final String token = arr.optString(i, "");
                    if (token.isEmpty()) continue;
                    int start = sb.length();
                    sb.append(token);
                    int end = sb.length();
                    sb.setSpan(new ClickableSpan() {
                        @Override public void onClick(View widget) {
                            try {
                                ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("placeholder", token));
                                Toast.makeText(act, "已复制 " + token, Toast.LENGTH_SHORT).show();
                            } catch (Throwable ignored) {
                            }
                        }
                    }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan(pal.primary), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.append("  ");
                }
            }
            TextView row = new TextView(act);
            row.setText(sb);
            row.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
            row.setTextColor(act.getResources().getColor(R.color.sub));
            row.setLineSpacing(dp(act, 4), 1f);
            row.setMovementMethod(LinkMovementMethod.getInstance());
            row.setHighlightColor(Color.TRANSPARENT);
            row.setPadding(0, dp(act, 8), 0, 0);
            col.addView(row);
            root.addView(col, cardLp(act));
            return;
        }

        if ("input".equals(type)) {
            boolean multiline = it.optBoolean("multiline", false);
            LinearLayout col = card(act);
            TextView lab = tv(act, label, 15, R.color.txt);
            lab.setTypeface(medium());
            col.addView(lab);
            final EditText et = new EditText(act);
            et.setText(p.getString(key, it.optString("default", "")));
            if (it.has("hint")) et.setHint(it.optString("hint", ""));
            et.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
            et.setSingleLine(!multiline);
            et.setGravity(multiline ? (Gravity.TOP | Gravity.START) : Gravity.CENTER_VERTICAL);
            et.setMinLines(multiline ? 2 : 1);
            if (multiline) et.setHorizontallyScrolling(false);
            et.setTextColor(act.getResources().getColor(R.color.txt));
            et.setHintTextColor(act.getResources().getColor(R.color.sub));
            et.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
            et.setBackground(ThemeTint.fieldBackground(act, pal));
            et.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    p.edit().putString(key, s.toString()).apply();
                }
            });
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            elp.topMargin = dp(act, 6);
            col.addView(et, elp);
            root.addView(col, cardLp(act));
            return;
        }

        if ("note".equals(type)) {
            LinearLayout box = new LinearLayout(act);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(roundBg(act, pal.secondaryContainer, 0));
            box.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 10));
            TextView t = tv(act, label, 13, R.color.txt);
            t.setTextColor(pal.onSecondaryContainer);
            t.setLineSpacing(dp(act, 3), 1f);
            box.addView(t);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(act, 10);
            root.addView(box, lp);
            return;
        }

        if ("example".equals(type)) {
            LinearLayout box = new LinearLayout(act);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(roundBg(act,
                    act.getResources().getColor(R.color.surfaceContainer),
                    act.getResources().getColor(R.color.outlineVariant)));
            box.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));

            String title = it.optString("title", "");
            if (!title.isEmpty()) {
                TextView h = tv(act, title, 12, R.color.sub);
                h.setTypeface(medium());
                h.setLetterSpacing(0.04f);
                box.addView(h);
            }
            StringBuilder sb2 = new StringBuilder();
            JSONArray lines = it.optJSONArray("lines");
            if (lines != null) {
                for (int i = 0; i < lines.length(); i++) {
                    if (i > 0) sb2.append('\n');
                    sb2.append(lines.optString(i, ""));
                }
            } else {
                sb2.append(label);
            }
            TextView body = tv(act, sb2.toString(), 15, R.color.txt);
            body.setTypeface(android.graphics.Typeface.MONOSPACE);
            body.setTextColor(pal.primary);
            body.setLineSpacing(dp(act, 4), 1f);
            body.setPadding(0, dp(act, 6), 0, 0);
            box.addView(body);

            String hint = it.optString("hint", "");
            if (!hint.isEmpty()) {
                TextView h2 = tv(act, hint, 12, R.color.sub);
                h2.setPadding(0, dp(act, 8), 0, 0);
                box.addView(h2);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(act, 10);
            root.addView(box, lp);
            return;
        }

        // text（默认）：分组小标题；未知未来类型安静跳过，不强制改壳
        if (!"text".equals(type)) return;
        TextView tv = tv(act, label + (it.has("value") ? "：" + it.optString("value") : ""), 13, R.color.primary);
        tv.setTextColor(pal.primary);
        tv.setTypeface(medium());
        tv.setLetterSpacing(0.03f);
        tv.setPadding(dp(act, 2), dp(act, 18), 0, dp(act, 2));
        root.addView(tv);
    }

    /** type=data：不铺条目，只渲染一行（标签 + 条数 + >），点击进通用全屏数据页。 */
    private static void addData(final Activity act, LinearLayout root, String label, String key,
                                final JSONObject it, final Dialog dialog) {
        String safe = key.replaceAll("[^a-zA-Z0-9_-]", "_");
        int count = 0;
        try {
            count = countDataItems(readDataRaw(act, safe));
        } catch (Throwable ignored) {
        }

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_card);
        row.setClickable(true);
        row.setFocusable(true);
        row.setPadding(dp(act, 14), dp(act, 12), dp(act, 10), dp(act, 12));

        TextView lab = tv(act, label, 16, R.color.txt);
        lab.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        row.addView(lab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView cnt = tv(act,
                count > 0 ? act.getString(R.string.panel_count, count) : act.getString(R.string.panel_not_fetched),
                12, R.color.sub);
        row.addView(cnt);

        TextView arrow = tv(act, ">", 16, R.color.sub);
        arrow.setPadding(dp(act, 8), 0, dp(act, 2), 0);
        row.addView(arrow);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                // 老约定：signature_history 走账户页（多 uin 分文件）；其余任意插件走通用数据列表页
                if ("signature_history".equals(key)) {
                    act.startActivity(new Intent(act, SignatureAccountsActivity.class));
                    return;
                }
                Intent i = new Intent(act, DataListActivity.class);
                i.putExtra("key", key);
                i.putExtra("label", label);
                putOpt(i, "titleField", it.optString("titleField", ""));
                putOpt(i, "timeField", it.optString("timeField", ""));
                putOpt(i, "subField", it.optString("subField", ""));
                putOpt(i, "copyField", it.optString("copyField", ""));
                act.startActivity(i);
            }
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(act, 12);
        root.addView(row, lp);
    }

    private static void putOpt(Intent i, String name, String value) {
        if (value != null && !value.isEmpty()) i.putExtra(name, value);
    }

    /** 读取 data json 原文：优先 /sdcard/qqxw/data，兼容回退 files/data。 */
    private static String readDataRaw(Context c, String safe) {
        try {
            java.io.File f = HostChannel.file("data", safe + ".json");
            if (!f.exists()) {
                f = new java.io.File(new java.io.File(c.getFilesDir(), "data"), safe + ".json");
            }
            if (!f.exists()) return null;
            return new String(PluginStore.readAll(f), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 数一下 data json 里有多少条：顶层数组、以及 items / list / data 三种对象形状都认。 */
    private static int countDataItems(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        try {
            String trim = raw.trim();
            if (trim.startsWith("[")) {
                return new JSONArray(trim).length();
            }
            JSONObject o = new JSONObject(trim);
            JSONArray a = o.optJSONArray("items");
            if (a == null) a = o.optJSONArray("list");
            if (a == null) a = o.optJSONArray("data");
            return a == null ? 0 : a.length();
        } catch (Throwable ignored) {
            return 0;
        }
    }
}