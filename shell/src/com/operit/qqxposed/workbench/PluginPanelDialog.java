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
            // schema 的 title 支持多语言（对象）→ 随设置里的语言切换
            name = PanelI18n.pick(schema, "title", null);
        }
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

        // QQ 版本适配行：已验证「适配 QQ x.y.z」，未验证「未验证 ·支持 …」（danger 色）
        String compatNote = QqCompat.panelNote(act, meta);
        if (compatNote != null && !compatNote.isEmpty()) {
            boolean ok = QqCompat.unverifiedNote(act, meta) == null;
            TextView compat = tv(act, compatNote, 12, ok ? R.color.sub : R.color.danger);
            compat.setPadding(0, dp(act, 3), 0, 0);
            root.addView(compat);
        }
        View divider = new View(act);
        divider.setBackgroundColor(act.getResources().getColor(R.color.line));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 1));
        dlp.topMargin = dp(act, 14);
        dlp.bottomMargin = dp(act, 4);
        root.addView(divider, dlp);

        // API v4 通用运行状态栏：任意插件只要写了 _queue / _progress，弹窗顶部即实时显示进度与一键停止
        final String stopCmdKey = resolveStopCommand(schema);
        final LinearLayout taskBar = new LinearLayout(act);
        taskBar.setOrientation(LinearLayout.HORIZONTAL);
        taskBar.setGravity(Gravity.CENTER_VERTICAL);
        taskBar.setBackground(roundBg(act, pal.primaryContainer, 0));
        taskBar.setPadding(dp(act, 12), dp(act, 10), dp(act, 10), dp(act, 10));
        taskBar.setVisibility(View.GONE);

        RingSpinner taskSpin = new RingSpinner(act);
        LinearLayout.LayoutParams tSpinLp = new LinearLayout.LayoutParams(dp(act, 18), dp(act, 18));
        tSpinLp.rightMargin = dp(act, 10);
        taskBar.addView(taskSpin, tSpinLp);

        LinearLayout taskTexts = new LinearLayout(act);
        taskTexts.setOrientation(LinearLayout.VERTICAL);
        final TextView taskTitle = tv(act, "", 13, R.color.onPrimaryContainer);
        taskTitle.setTypeface(medium());
        taskTitle.setSingleLine(true);
        taskTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        taskTitle.setTextColor(pal.onPrimaryContainer);
        final TextView taskSub = tv(act, "", 12, R.color.onPrimaryContainer);
        taskSub.setSingleLine(true);
        taskSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        taskSub.setTextColor(pal.onPrimaryContainer);
        taskSub.setAlpha(0.85f);
        taskTexts.addView(taskTitle);
        taskTexts.addView(taskSub);
        taskBar.addView(taskTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView taskStop = tv(act, act.getString(R.string.stop_refresh), 12, R.color.onPrimary);
        taskStop.setTypeface(medium());
        taskStop.setGravity(Gravity.CENTER);
        taskStop.setPadding(dp(act, 12), dp(act, 6), dp(act, 12), dp(act, 6));
        ThemeTint.primaryButton(taskStop, pal);
        taskStop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                p.edit().putString("_act_" + stopCmdKey, String.valueOf(System.currentTimeMillis())).apply();
                Toast.makeText(act, act.getString(R.string.panel_stop_sent), Toast.LENGTH_SHORT).show();
                taskStop.setEnabled(false);
                taskStop.setAlpha(0.55f);
                v.postDelayed(() -> { taskStop.setEnabled(true); taskStop.setAlpha(1f); }, 1200L);
            }
        });
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stopLp.leftMargin = dp(act, 8);
        taskBar.addView(taskStop, stopLp);

        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tbLp.topMargin = dp(act, 10);
        root.addView(taskBar, tbLp);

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
        // 弹窗内实时轮询 _queue / _progress（活跃 300ms / 空闲 1500ms），关闭即停
        final android.os.Handler taskHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        final boolean[] dialogOpen = {true};
        final Runnable taskPoll = new Runnable() {
            @Override public void run() {
                if (!dialogOpen[0]) return;
                boolean running = updateTaskBanner(p, taskBar, taskTitle, taskSub);
                taskHandler.postDelayed(this, running ? 300L : 1500L);
            }
        };
        taskHandler.post(taskPoll);

        // 面板里改过的值要同步回列表行，并停止轮询
        dialog.setOnDismissListener(d -> {
            dialogOpen[0] = false;
            taskHandler.removeCallbacks(taskPoll);
            if (onChanged != null) onChanged.run();
        });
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

    private static String resolveStopCommand(JSONObject schema) {
        if (schema == null) return "stop";
        JSONArray items = schema.optJSONArray("items");
        if (items == null) return "stop";
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            JSONObject cmds = it.optJSONObject("commands");
            if (cmds != null) {
                String s = cmds.optString("stop", "");
                if (!s.isEmpty()) return s;
            }
        }
        return "stop";
    }

    private static boolean updateTaskBanner(SharedPreferences p, LinearLayout bar,
                                            TextView title, TextView sub) {
        String queue = p.getString("_queue", "").trim();
        if (queue.isEmpty()) {
            if (bar.getVisibility() != View.GONE) bar.setVisibility(View.GONE);
            return false;
        }
        String[] parts = queue.split("[,\\s]+");
        int qCount = 0;
        String first = "";
        for (String s : parts) {
            if (!s.isEmpty()) {
                if (first.isEmpty()) first = s;
                qCount++;
            }
        }
        if (qCount == 0) {
            if (bar.getVisibility() != View.GONE) bar.setVisibility(View.GONE);
            return false;
        }
        String prog = p.getString("_progress", "").trim();
        android.content.Context c = title.getContext();
        String tText = qCount > 1
                ? c.getString(R.string.panel_task_queued, qCount)
                : c.getString(R.string.panel_task_single, first);
        String sText = c.getString(R.string.panel_task_working);
        if (!prog.isEmpty()) {
            String[] pp = prog.split(":", 4);
            if (pp.length >= 3) {
                String who = pp[0];
                String cur = pp[1];
                String tot = pp[2];
                String stg = pp.length >= 4 ? pp[3] : "";
                StringBuilder sb = new StringBuilder();
                if (!who.isEmpty()) sb.append(who).append(" · ");
                if (!tot.isEmpty() && !"0".equals(tot)) {
                    sb.append(c.getString(R.string.panel_task_count_total, cur, tot));
                } else {
                    sb.append(c.getString(R.string.panel_task_count, cur));
                }
                if (!stg.isEmpty()) sb.append(" · ").append(stg);
                sText = sb.toString();
            } else {
                sText = prog;
            }
        }
        if (bar.getVisibility() != View.VISIBLE) bar.setVisibility(View.VISIBLE);
        if (!tText.contentEquals(title.getText())) title.setText(tText);
        if (!sText.contentEquals(sub.getText())) sub.setText(sText);
        return true;
    }

    private static void addItem(final Activity act, LinearLayout root,
                                final SharedPreferences p, final JSONObject it,
                                final Dialog dialog, final String id,
                                final ThemeManager.Palette pal) {
        String type = it.optString("type", "text");
        String key = it.optString("key", "");
        // label 支持多语言对象；note 旧写法把正文写在 text 字段里，这里一并兜住
        String labelRaw = PanelI18n.pick(it, "label", key);
        if (labelRaw == null || labelRaw.isEmpty()) labelRaw = PanelI18n.pick(it, "text", "");
        final String label = labelRaw;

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
            String desc = PanelI18n.pick(it, "desc", "");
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
            // values = 存 prefs 的值（保持原样），labels = 当前语言下的显示名
            final List<String> values = new ArrayList<String>();
            final List<String> labels = new ArrayList<String>();
            PanelI18n.parseOptions(opts, values, labels);
            final String def = PanelI18n.resolve(it.opt("default"),
                    values.isEmpty() ? "" : values.get(0));

            LinearLayout box = card(act);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            box.setClickable(true);
            box.setFocusable(true);
            TextView lab = tv(act, label, 15, R.color.txt);
            lab.setTypeface(medium());
            row.addView(lab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView valView = tv(act,
                    PanelI18n.labelOf(p.getString(key, def), values, labels), 14, R.color.primary);
            valView.setTextColor(pal.primary);
            valView.setTypeface(medium());
            row.addView(valView);
            box.addView(row);
            box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    final String cur = p.getString(key, def);
                    int idx = values.indexOf(cur);
                    if (idx < 0) idx = 0;
                    AlertDialog dlg = new AlertDialog.Builder(act)
                            .setTitle(label)
                            .setSingleChoiceItems(labels.toArray(new String[0]), idx,
                                    new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int which) {
                                            p.edit().putString(key, values.get(which)).apply();
                                            valView.setText(labels.get(which));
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

        if ("data".equals(type) || "collection".equals(type)) {
            addData(act, root, id, label, key, it, dialog);
            return;
        }

        if ("checklist".equals(type)) {
            addChecklist(act, root, p, it, label, pal);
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
                                Toast.makeText(act, act.getString(R.string.toast_copied_token, token),
                                        Toast.LENGTH_SHORT).show();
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
            LinearLayout headRow = new LinearLayout(act);
            headRow.setOrientation(LinearLayout.HORIZONTAL);
            headRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView lab = tv(act, label, 15, R.color.txt);
            lab.setTypeface(medium());
            headRow.addView(lab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final TextView clearBtn = tv(act, act.getString(R.string.panel_clear), 12, R.color.primary);
            clearBtn.setTextColor(pal.primary);
            clearBtn.setPadding(dp(act, 8), dp(act, 2), dp(act, 2), dp(act, 2));
            clearBtn.setBackground(ThemeTint.touchBg(pal));
            headRow.addView(clearBtn);
            col.addView(headRow);

            final EditText et = new EditText(act);
            et.setText(p.getString(key, PanelI18n.resolve(it.opt("default"), "")));
            // 声明了 accountsKey：输入框回填「已存 QQ 列表」，与账户页保持一致
            String accKeyIn = it.optString("accountsKey", "");
            if (!accKeyIn.isEmpty()) {
                String joined = accountsJoined(act, accKeyIn);
                if (!joined.isEmpty()) {
                    et.setText(joined);
                    p.edit().putString(key, joined).apply();
                }
            }
            clearBtn.setVisibility(et.getText().length() > 0 ? View.VISIBLE : View.GONE);
            clearBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { et.setText(""); }
            });
            if (it.has("hint")) et.setHint(PanelI18n.pick(it, "hint", ""));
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
                    String val = s == null ? "" : s.toString();
                    clearBtn.setVisibility(val.isEmpty() ? View.GONE : View.VISIBLE);
                    p.edit().putString(key, val).apply();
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

            String title = PanelI18n.pick(it, "title", "");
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
                    sb2.append(PanelI18n.resolve(lines.opt(i), lines.optString(i, "")));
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

            String hint = PanelI18n.pick(it, "hint", "");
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
    private static void addData(final Activity act, LinearLayout root, final String pluginId,
                                final String label, String key,
                                final JSONObject it, final Dialog dialog) {
        String safe = key.replaceAll("[^a-zA-Z0-9_-]", "_");
        int count = 0;
        try {
            // 声明了 accountsKey 的数据项：条数 = 所有已存 QQ 的条数之和
            String accKey = it.optString("indexKey", it.optString("accountsKey", ""));
            if (!accKey.isEmpty()) {
                count = countUinData(act, accKey, it.optString("dataPrefix", key));
            } else {
                count = countDataItems(readDataRaw(act, safe));
            }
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
                // 通用 collection / 声明式 accounts → 任意插件无需改壳即可复用多实体列表页
                String type = it.optString("type", "data");
                String page = it.optString("accounts", "");
                String indexKey = it.optString("indexKey", it.optString("accountsKey", ""));
                boolean isGenericCollection = "collection".equals(type) || !indexKey.isEmpty();
                if (isGenericCollection || !page.isEmpty() || "signature_history".equals(key)) {
                    Intent ai = new Intent(act, SignatureAccountsActivity.class);
                    if (!page.isEmpty()) ai.putExtra("page", page);
                    if (isGenericCollection) {
                        String pid = it.optString("pluginId", pluginId);
                        String dp = it.optString("dataPrefix", key);
                        if (pid != null && !pid.isEmpty()) ai.putExtra("pluginId", pid);
                        if (!indexKey.isEmpty()) ai.putExtra("accountsKey", indexKey);
                        if (dp != null && !dp.isEmpty()) ai.putExtra("dataPrefix", dp);
                        putOpt(ai, "titleText", label);
                        if (it.has("emptyText")) putOpt(ai, "emptyText", PanelI18n.pick(it, "emptyText", ""));
                        if (it.has("idLabel")) putOpt(ai, "idLabel", PanelI18n.pick(it, "idLabel", ""));
                        JSONObject cmds = it.optJSONObject("commands");
                        if (cmds != null) {
                            putOpt(ai, "cmdFetchOne", cmds.optString("fetchOne", ""));
                            putOpt(ai, "cmdFetchAll", cmds.optString("fetchAll", ""));
                            putOpt(ai, "cmdStop", cmds.optString("stop", ""));
                        }
                        JSONObject detail = it.optJSONObject("detail");
                        if (detail != null) {
                            putOpt(ai, "detailConfig", detail.toString());
                        }
                    }
                    act.startActivity(ai);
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

    /** 读 accountsKey 声明的已存 QQ 列表（data/&lt;accountsKey&gt;.json 的 uins 数组）。 */
    private static java.util.List<String> accountsUinsOf(Context c, String accountsKey) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        String raw = readDataRaw(c, accountsKey);
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray a = new JSONObject(raw.trim()).optJSONArray("uins");
            if (a == null) return out;
            for (int i = 0; i < a.length(); i++) {
                String s = a.optString(i, "");
                if (!s.isEmpty() && !out.contains(s)) out.add(s);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** accountsKey 的已存 QQ 列表，逗号连接（用于回填 input）。 */
    private static String accountsJoined(Context c, String accountsKey) {
        StringBuilder sb = new StringBuilder();
        for (String u : accountsUinsOf(c, accountsKey)) {
            if (sb.length() > 0) sb.append(',');
            sb.append(u);
        }
        return sb.toString();
    }

    /** 单个 uin 的数据条数：优先 &lt;prefix&gt;_&lt;uin&gt;.json；缺失时回退 legacy（uin 字段吻合才算）。 */
    private static int countOfUin(Context c, String prefix, String uin) {
        String raw = readDataRaw(c, prefix + "_" + uin);
        if (raw != null) return jsonCount(raw);
        String leg = readDataRaw(c, prefix);
        if (leg != null) {
            try {
                if (uin.equals(new JSONObject(leg.trim()).optString("uin", ""))) return jsonCount(leg);
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }

    /** 多个 uin 的数据条数之和。 */
    private static int countUinData(Context c, String accountsKey, String prefix) {
        int sum = 0;
        for (String u : accountsUinsOf(c, accountsKey)) sum += countOfUin(c, prefix, u);
        return sum;
    }

    /** 数 data json 的条目数：优先顶层 count，其次 items / list / data 数组长度。 */
    private static int jsonCount(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        try {
            String trim = raw.trim();
            if (trim.startsWith("[")) return new JSONArray(trim).length();
            JSONObject o = new JSONObject(trim);
            int n = o.optInt("count", -1);
            if (n >= 0) return n;
            return countDataItems(trim);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    // ------------------------------------------------------------ type=checklist

    /**
     * type=checklist：读 /sdcard/qqxw/data/<dataKey>.json 的条目，逐条勾选，
     * 勾选集写回 prefs[key]（换行分隔，插件用 getConfig(key) 读）。
     * schema 可选：valueField（条目里当值用的字段）、titleField、subField、
     * selectAll / invert（两个文字按钮的文案，缺省不显示）。
     * 数据文件被插件改写（putData）后自动重画（800ms 轮询 mtime，弹窗关掉即停）。
     */
    private static void addChecklist(final Activity act, final LinearLayout root,
                                     final SharedPreferences p, final JSONObject it,
                                     final String label, final ThemeManager.Palette pal) {
        final String key = it.optString("key", "");
        final String dataKey = it.optString("dataKey", key);
        final String valueField = it.optString("valueField", "");
        final String titleField = it.optString("titleField", "title");
        final String subField = it.optString("subField", "");

        final LinearLayout card = card(act);

        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView lab = tv(act, label, 15, R.color.txt);
        lab.setTypeface(medium());
        head.addView(lab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView countView = tv(act, "", 12, R.color.sub);
        head.addView(countView);
        card.addView(head);

        final LinearLayout rows = new LinearLayout(act);
        rows.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(act, 4);
        card.addView(rows, rlp);

        final Checklist ck = new Checklist(act, p, key, dataKey, valueField,
                titleField, subField, pal, rows, countView);

        // 动作行（小号文字按钮）：「全选」当全部勾上时变「全不选」 · 反选
        final String allLabel = PanelI18n.pick(it, "selectAll", "");
        final String noneLabel = PanelI18n.pick(it, "selectNone", "");
        final String invLabel = PanelI18n.pick(it, "invert", "");
        if (!allLabel.isEmpty() || !invLabel.isEmpty()) {
            LinearLayout bar = new LinearLayout(act);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            if (!allLabel.isEmpty()) {
                TextView b = checkAction(act, allLabel, pal);
                ck.allBtn = b;
                ck.allLabel = allLabel;
                ck.noneLabel = noneLabel.isEmpty() ? act.getString(R.string.sel_none) : noneLabel;
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { ck.toggleAll(); }
                });
                bar.addView(b);
            }
            if (!invLabel.isEmpty()) {
                TextView b = checkAction(act, invLabel, pal);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { ck.invert(); }
                });
                bar.addView(b);
            }
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = dp(act, 2);
            card.addView(bar, 1, blp);
        }

        ck.reload();
        ck.render();

        final long[] lastM = { dataMtime(act, dataKey) };
        card.postDelayed(new Runnable() {
            @Override public void run() {
                if (card.getWindowToken() == null) return;
                long m = dataMtime(act, dataKey);
                if (m != lastM[0]) {
                    lastM[0] = m;
                    ck.reload();
                    ck.render();
                }
                card.postDelayed(this, 800L);
            }
        }, 800L);

        root.addView(card, cardLp(act));
    }

    private static TextView checkAction(Activity act, String text, ThemeManager.Palette pal) {
        TextView t = tv(act, text, 13, R.color.primary);
        t.setTextColor(pal.primary);
        t.setTypeface(medium());
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(act, 12), 0, dp(act, 12), 0);
        t.setBackground(ThemeTint.touchBg(pal));
        t.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 44)));
        return t;
    }

    /** 取条目里当值/标题用的字段（主字段 → 兜底字段 → 常用字段名）。 */
    private static String pickField(JSONObject o, String primary, String fallback) {
        if (primary != null && !primary.isEmpty()) {
            String v = o.optString(primary, "");
            if (!v.isEmpty()) return v;
        }
        if (fallback != null && !fallback.isEmpty()) {
            String v = o.optString(fallback, "");
            if (!v.isEmpty()) return v;
        }
        String[] alts = {"value", "id", "uin", "text", "title", "name", "content", "msg"};
        for (String a : alts) {
            String v = o.optString(a, "");
            if (!v.isEmpty()) return v;
        }
        return "";
    }

    private static JSONArray readDataArray(Context c, String key) {
        try {
            String safe = key == null ? "_" : key.replaceAll("[^a-zA-Z0-9_-]", "_");
            String raw = readDataRaw(c, safe);
            if (raw == null) return null;
            String t = raw.trim();
            if (t.startsWith("[")) return new JSONArray(t);
            JSONObject o = new JSONObject(t);
            JSONArray a = o.optJSONArray("items");
            if (a == null) a = o.optJSONArray("list");
            if (a == null) a = o.optJSONArray("data");
            return a;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long dataMtime(Context c, String key) {
        try {
            String safe = key == null ? "_" : key.replaceAll("[^a-zA-Z0-9_-]", "_");
            java.io.File f = HostChannel.file("data", safe + ".json");
            if (f.exists()) return f.lastModified() * 1000L + f.length();
            java.io.File f2 = new java.io.File(new java.io.File(c.getFilesDir(), "data"), safe + ".json");
            return f2.exists() ? f2.lastModified() * 1000L + f2.length() : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    /** checklist 状态机：勾选集 ↔ prefs[key]（换行分隔）。 */
    private static final class Checklist {
        final Activity act;
        final SharedPreferences p;
        final String key, dataKey, valueField, titleField, subField;
        final ThemeManager.Palette pal;
        final LinearLayout rows;
        final TextView countView;
        final java.util.LinkedHashSet<String> sel = new java.util.LinkedHashSet<String>();
        JSONArray data;
        TextView allBtn;
        String allLabel = "", noneLabel = "";

        /** 全选按钮文案随状态变：全勾上→全不选，否则→全选。 */
        void updateAllLabel() {
            if (allBtn == null) return;
            List<String> all = values();
            boolean covers = !all.isEmpty();
            for (String v : all) { if (!sel.contains(v)) { covers = false; break; } }
            allBtn.setText(covers ? noneLabel : allLabel);
        }

        Checklist(Activity act, SharedPreferences p, String key, String dataKey, String valueField,
                  String titleField, String subField, ThemeManager.Palette pal,
                  LinearLayout rows, TextView countView) {
            this.act = act;
            this.p = p;
            this.key = key;
            this.dataKey = dataKey;
            this.valueField = valueField;
            this.titleField = titleField;
            this.subField = subField;
            this.pal = pal;
            this.rows = rows;
            this.countView = countView;
        }

        void reload() {
            sel.clear();
            String cur = p.getString(key, "");
            if (cur != null) {
                for (String s : cur.split("[\\s,;，；]+")) {
                    String t = s.trim();
                    if (!t.isEmpty()) sel.add(t);
                }
            }
            data = readDataArray(act, dataKey);
        }

        void persist() {
            StringBuilder sb = new StringBuilder();
            for (String s : sel) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(s);
            }
            p.edit().putString(key, sb.toString()).apply();
        }

        List<String> values() {
            List<String> out = new ArrayList<String>();
            if (data == null) return out;
            for (int i = 0; i < data.length(); i++) {
                JSONObject o = data.optJSONObject(i);
                if (o == null) continue;
                String v = pickField(o, valueField, "");
                if (!v.isEmpty() && !out.contains(v)) out.add(v);
            }
            return out;
        }

        void toggleAll() {
            List<String> all = values();
            if (all.isEmpty()) return;
            boolean covers = true;
            for (String v : all) {
                if (!sel.contains(v)) { covers = false; break; }
            }
            sel.clear();
            if (!covers) sel.addAll(all);
            persist();
            render();
        }

        void invert() {
            for (String v : values()) {
                if (sel.contains(v)) sel.remove(v); else sel.add(v);
            }
            persist();
            render();
        }

        void render() {
            rows.removeAllViews();
            updateAllLabel();
            if (data == null || data.length() == 0) {
                TextView e = tv(act, act.getString(R.string.panel_not_fetched), 12, R.color.sub);
                e.setPadding(dp(act, 2), dp(act, 8), 0, dp(act, 2));
                rows.addView(e);
                countView.setText("");
                return;
            }
            int n = 0;
            for (int i = 0; i < data.length(); i++) {
                final JSONObject o = data.optJSONObject(i);
                if (o == null) continue;
                final String v = pickField(o, valueField, "");
                if (v.isEmpty()) continue;
                String title = pickField(o, titleField, "title");
                String sub = subField.isEmpty() ? "" : o.optString(subField, "");
                final boolean on = sel.contains(v);

                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(act, 44));
                row.setPadding(dp(act, 2), dp(act, 4), dp(act, 2), dp(act, 4));
                row.setBackground(ThemeTint.touchBg(pal));
                row.setClickable(true);

                TextView box = new TextView(act);
                box.setText(on ? "✓" : "");
                box.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
                box.setTextColor(pal.onPrimary);
                box.setGravity(Gravity.CENTER);
                android.graphics.drawable.GradientDrawable gd =
                        new android.graphics.drawable.GradientDrawable();
                gd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                if (on) {
                    gd.setColor(pal.primary);
                } else {
                    gd.setColor(Color.TRANSPARENT);
                    gd.setStroke(Math.max(1, dp(act, 2)), pal.primary);
                }
                box.setBackground(gd);
                row.addView(box, new LinearLayout.LayoutParams(dp(act, 22), dp(act, 22)));

                TextView t = tv(act, title, 14, R.color.txt);
                t.setSingleLine(true);
                t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                tlp.leftMargin = dp(act, 12);
                row.addView(t, tlp);

                if (!sub.isEmpty()) {
                    TextView st = tv(act, sub, 12, R.color.sub);
                    st.setPadding(dp(act, 8), 0, 0, 0);
                    row.addView(st);
                }

                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View w) {
                        if (sel.contains(v)) sel.remove(v); else sel.add(v);
                        persist();
                        render();
                    }
                });
                rows.addView(row);
                n++;
            }
            countView.setText(sel.size() + " / " + n);
        }
    }
}