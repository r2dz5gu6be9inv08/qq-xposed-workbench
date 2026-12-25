package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 统一的「选插件 / 选分组」弹窗：
 *  - 树形列表（分组可展开，支持嵌套分组）；展开后子级左侧带竖线（嵌套几层就几根）；
 *  - 面板高度固定，内部滚动；
 *  - ADD 模式：进来就是多选（恒为多选态，不能退出）；右上角 × 直接关掉整个面板；
 *    出现「全选/全不选 + 反选」；左下角「+」新建分组（圆角方 +）、「导入插件」（自绘回车箭头，onImport 回调）；右下角确认；
 *    勾选分组 → 组内插件（含嵌套子组）一起勾上；取消勾某个插件 → 它的祖先分组一起取消；
 *    手动把组内插件全勾上 → 不会自动把分组勾上（联动是单向的）。
 *  - DEST 模式：单选一个目标分组（可展开找嵌套子分组）；allowRoot 时顶部多一行「根（移出分组）」。
 * onPick 返回 keys：ADD = ["p:id","g:gid",...]；DEST = ["g:gid"] 或 ["root"]。
 */
public final class GroupPickerDialog {

    public interface OnPick {
        void onPick(List<String> keys);
    }

    /** 面板左下角「导入插件」按钮回调；传 null 就不显示这个按钮。 */
    public interface OnImport {
        void onImport();
    }

    private GroupPickerDialog() {}

    /** 挑条目（插件 / 分组，多选）加进 intoGid 这个分组；自动排除 intoGid 自己的子树（防环）。 */
    public static void showAdd(Activity act, String title, String intoGid, OnPick cb) {
        showAdd(act, title, intoGid, cb, null);
    }

    public static void showAdd(Activity act, String title, String intoGid, OnPick cb, OnImport onImport) {
        new Impl(act, title, Impl.MODE_ADD, intoGid, false, cb, onImport).show();
    }

    /** 单选取一个目标分组；allowRoot=true 时顶部额外给「根（移出分组）」一行（返 "root"）。 */
    public static void showPickGroup(Activity act, String title, boolean allowRoot, OnPick cb) {
        new Impl(act, title, Impl.MODE_DEST, null, allowRoot, cb, null).show();
    }

    private static final class Impl {
        static final int MODE_ADD = 0;
        static final int MODE_DEST = 1;

        final Activity act;
        final String title;
        final int mode;
        final String intoGid;   // ADD：排除的子树根
        final boolean allowRoot;
        final OnPick cb;
        final OnImport onImport;

        JSONObject cfg;      // 非 final：左下角「+」新建分组后要整体重读
        JSONArray groups;
        final ThemeManager.Palette pal;

        final LinkedHashSet<String> selected = new LinkedHashSet<String>();
        final Set<String> expanded = new LinkedHashSet<String>();
        /** ADD 模式里所有可勾的 key（不受折叠影响：折叠着的子项也算在内）。 */
        final List<String> selectable = new ArrayList<String>();
        final Set<String> selectableSet = new LinkedHashSet<String>();
        /** 子 key → 父分组 key（顶层为 null）。勾选联动靠它找祖先。 */
        final Map<String, String> parentKey = new HashMap<String, String>();
        final Map<String, PluginStore.Meta> metaCache = new HashMap<String, PluginStore.Meta>();
        final Map<String, JSONObject> schemaCache = new HashMap<String, JSONObject>();
        boolean selectionMode;

        LinearLayout listBox;
        LinearLayout actionRow;
        ScrollView scroll;
        TextView allToggle;
        TextView countView;
        ImageView multiBtn;
        Dialog dialog;

        Impl(Activity act, String title, int mode, String intoGid, boolean allowRoot,
             OnPick cb, OnImport onImport) {
            this.act = act;
            this.title = title;
            this.mode = mode;
            this.intoGid = intoGid;
            this.allowRoot = allowRoot;
            this.cb = cb;
            this.onImport = onImport;
            this.cfg = WorkbenchData.cfg(act);
            this.groups = WorkbenchData.groups(cfg);
            this.pal = ThemeManager.palette(act);
            this.selectionMode = (mode == MODE_ADD);   // ADD 模式进来就是多选
            if (mode == MODE_ADD) buildSelectable();
            buildParents();
        }

        int dp(int v) {
            return (int) (v * act.getResources().getDisplayMetrics().density);
        }

        int dp(float v) {
            return (int) (v * act.getResources().getDisplayMetrics().density);
        }

        android.graphics.Typeface medium() {
            return android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL);
        }

        TextView tv(String text, float sizeSp, int colorRes) {
            TextView t = new TextView(act);
            t.setText(text);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
            t.setTextColor(act.getResources().getColor(colorRes));
            return t;
        }

        TextView chip(String text) {
            TextView t = tv(text, 13, R.color.txt);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(14), dp(6), dp(14), dp(6));
            t.setBackground(ThemeTint.chip(act, pal, false));
            t.setTextColor(pal.onSecondaryContainer);
            t.setTypeface(medium());
            return t;
        }

        // ------------------------------------------------------------ 树结构索引

        /** 可勾集合：整个 config 的 ADD 候选（排除 intoGid 子树）。 */
        void buildSelectable() {
            selectable.clear();
            selectableSet.clear();
            collectSelectable(WorkbenchData.root(cfg), new HashSet<String>());
        }

        void collectSelectable(JSONArray items, Set<String> seen) {
            for (int i = 0; i < items.length(); i++) {
                String e = items.optString(i, "");
                if (e.startsWith("p:")) {
                    if (selectableSet.add(e)) selectable.add(e);
                } else if (e.startsWith("g:")) {
                    String gid = e.substring(2);
                    if (gid.equals(intoGid)) continue;   // 防环：排除自己子树
                    if (!seen.add(gid)) continue;
                    if (selectableSet.add(e)) selectable.add(e);
                    JSONObject g = WorkbenchData.findGroup(groups, gid);
                    if (g != null) collectSelectable(WorkbenchData.groupItems(g), seen);
                }
            }
        }

        /** 建 child → parent 映射（顶层 parent 为 null）。 */
        void buildParents() {
            parentKey.clear();
            walkParents(WorkbenchData.root(cfg), null, new HashSet<String>());
        }

        void walkParents(JSONArray items, String parent, Set<String> seen) {
            for (int i = 0; i < items.length(); i++) {
                String e = items.optString(i, "");
                if (e.isEmpty()) continue;
                parentKey.put(e, parent);
                if (e.startsWith("g:")) {
                    String gid = e.substring(2);
                    if (!seen.add(gid)) continue;
                    JSONObject g = WorkbenchData.findGroup(groups, gid);
                    if (g != null) walkParents(WorkbenchData.groupItems(g), e, seen);
                }
            }
        }

        /** 某分组下的全部可勾 key（嵌套子组 + 插件，递归）。 */
        void collectDescendants(String gid, List<String> out) {
            JSONObject g = WorkbenchData.findGroup(groups, gid);
            if (g == null) return;
            JSONArray items = WorkbenchData.groupItems(g);
            for (int i = 0; i < items.length(); i++) {
                String e = items.optString(i, "");
                if (e.startsWith("p:")) {
                    if (selectableSet.contains(e) && !out.contains(e)) out.add(e);
                } else if (e.startsWith("g:")) {
                    if (selectableSet.contains(e) && !out.contains(e)) out.add(e);
                    collectDescendants(e.substring(2), out);
                }
            }
        }

        // ------------------------------------------------------------ show

        void show() {
            dialog = new Dialog(act);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            LinearLayout root = new LinearLayout(act);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundResource(R.drawable.bg_dialog);
            root.setPadding(dp(20), dp(18), dp(20), dp(14));

            // 标题行：标题 + 右上 ×（ADD 模式）
            LinearLayout titleRow = new LinearLayout(act);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView titleView = tv(title, 20, R.color.txt);
            titleView.setTypeface(medium());
            titleView.setSingleLine(true);
            titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titleRow.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (mode == MODE_ADD) {
                // 右上 × = 关掉整个面板（ADD 模式恒为多选态，没有「退出多选」这回事）
                multiBtn = new ImageView(act);
                multiBtn.setImageResource(R.drawable.ic_close_24);
                multiBtn.setContentDescription(act.getString(R.string.act_close));
                multiBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
                multiBtn.setBackground(ThemeTint.ovalFilled(pal.primary));
                multiBtn.setColorFilter(pal.onPrimary);
                multiBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { dialog.dismiss(); }
                });
                titleRow.addView(multiBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
            }
            root.addView(titleRow);

            // 动作行（仅 ADD 多选时显示）：全选/全不选 + 反选 + 计数
            actionRow = new LinearLayout(act);
            actionRow.setOrientation(LinearLayout.HORIZONTAL);
            actionRow.setGravity(Gravity.CENTER_VERTICAL);
            actionRow.setPadding(0, dp(8), 0, dp(4));
            allToggle = chip(act.getString(R.string.sel_all));
            allToggle.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { toggleAll(); }
            });
            actionRow.addView(allToggle, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
            TextView invertBtn = chip(act.getString(R.string.sel_invert));
            invertBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { invert(); }
            });
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
            ilp.leftMargin = dp(8);
            actionRow.addView(invertBtn, ilp);
            countView = tv("", 12, R.color.sub);
            countView.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            actionRow.addView(countView, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            root.addView(actionRow);

            // 固定高度的滚动列表
            scroll = new ScrollView(act);
            scroll.setVerticalScrollBarEnabled(true);
            DisplayMetrics dm = act.getResources().getDisplayMetrics();
            int listH = Math.min(dp(360), (int) (dm.heightPixels * 0.5f));
            scroll.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, listH));
            listBox = new LinearLayout(act);
            listBox.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(listBox);
            root.addView(scroll);

            // 底部：左下「+ 新建分组」（圆角方 + 自绘图标）→ 「导入插件」（自绘回车箭头）→ 右下确认
            LinearLayout btnRow = new LinearLayout(act);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.CENTER_VERTICAL);
            btnRow.setPadding(0, dp(10), 0, 0);

            if (mode == MODE_ADD) {
                ImageView addGroup = new ImageView(act);
                addGroup.setImageResource(R.drawable.ic_add_24);
                addGroup.setColorFilter(pal.onSecondaryContainer);
                addGroup.setPadding(dp(10), dp(10), dp(10), dp(10));
                addGroup.setBackground(ThemeTint.chip(act, pal, false));
                addGroup.setContentDescription(act.getString(R.string.btn_new_group));
                addGroup.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { promptNewGroup(); }
                });
                btnRow.addView(addGroup, new LinearLayout.LayoutParams(dp(44), dp(44)));
            }

            if (onImport != null) {
                ImageView imp = new ImageView(act);
                imp.setImageResource(R.drawable.ic_return_24);   // 自绘回车箭头（不是字体字符）
                imp.setColorFilter(pal.onSecondaryContainer);
                imp.setPadding(dp(10), dp(10), dp(10), dp(10));
                imp.setBackground(ThemeTint.chip(act, pal, false));
                imp.setContentDescription(act.getString(R.string.btn_import_plugin));
                imp.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dialog.dismiss();
                        onImport.onImport();
                    }
                });
                LinearLayout.LayoutParams impLp = new LinearLayout.LayoutParams(dp(44), dp(44));
                impLp.leftMargin = dp(8);
                btnRow.addView(imp, impLp);
            }

            View spacer = new View(act);
            btnRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

            TextView ok = tv(act.getString(R.string.act_confirm), 15, R.color.txt);
            ok.setGravity(Gravity.CENTER);
            ok.setTypeface(medium());
            ok.setPadding(dp(22), 0, dp(22), 0);
            ThemeTint.primaryButton(ok, pal);
            ok.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { confirm(); }
            });
            LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
            okLp.leftMargin = dp(8);
            btnRow.addView(ok, okLp);
            root.addView(btnRow);

            dialog.setContentView(root);
            ThemeTint.apply(root, pal);
            dialog.setCanceledOnTouchOutside(true);
            dialog.show();
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                w.setDimAmount(0.55f);
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.width = (int) (dm.widthPixels * 0.9f);
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
                lp.gravity = Gravity.CENTER;
                w.setAttributes(lp);
            }

            updateMultiBtn();
            rebuild();
        }

        void updateMultiBtn() {
            if (multiBtn == null) return;
            multiBtn.setBackground(ThemeTint.ovalFilled(pal.primary));
            multiBtn.setColorFilter(pal.onPrimary);
        }

        /** 重读配置 → 重建候选集 / 父子映射 / 列表（左下角「+」新建分组后调用）。 */
        void reloadCfg() {
            cfg = WorkbenchData.cfg(act);
            groups = WorkbenchData.groups(cfg);
            buildParents();
            if (mode == MODE_ADD) buildSelectable();
            rebuild();
        }

        /** 左下角「+」：就地新建分组（挂根级），建完刷新列表。 */
        void promptNewGroup() {
            final EditText et = new EditText(act);
            et.setHint(R.string.hint_group_name);
            new AlertDialog.Builder(act)
                    .setTitle(R.string.dlg_new_group)
                    .setView(et)
                    .setPositiveButton(R.string.act_create, new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            String name = et.getText().toString().trim();
                            if (name.isEmpty()) name = act.getString(R.string.group_new_default);
                            JSONObject c = WorkbenchData.cfg(act);
                            JSONArray gs = WorkbenchData.groups(c);
                            String gid = WorkbenchData.newGroupId();
                            JSONObject g = new JSONObject();
                            try {
                                g.put("id", gid);
                                g.put("name", name);
                                g.put("items", new JSONArray());
                                gs.put(g);
                                WorkbenchData.root(c).put("g:" + gid);
                                WorkbenchData.save(act, c);
                            } catch (Throwable ignored) {}
                            reloadCfg();
                        }
                    })
                    .setNegativeButton(R.string.act_cancel, null)
                    .show();
        }

        // ------------------------------------------------------------ render

        void rebuild() {
            int sy = scroll != null ? scroll.getScrollY() : 0;
            listBox.removeAllViews();

            if (mode == MODE_DEST && allowRoot) addRootRow();
            renderContainer(WorkbenchData.root(cfg), 0);

            if (listBox.getChildCount() == 0) {
                TextView e = tv(act.getString(R.string.toast_no_plugin_to_add), 13, R.color.sub);
                e.setPadding(dp(4), dp(20), dp(4), dp(20));
                listBox.addView(e);
            }

            // 动作行仅 ADD 模式显示（ADD 恒为多选）；全选标签随「是否全选」切换
            boolean showActions = (mode == MODE_ADD);
            actionRow.setVisibility(showActions ? View.VISIBLE : View.GONE);
            if (showActions) {
                boolean all = !selectable.isEmpty() && selected.containsAll(selectable);
                allToggle.setText(all ? R.string.sel_none : R.string.sel_all);
                countView.setText(selected.size() + " / " + selectable.size());
            }

            final int sy2 = sy;
            if (scroll != null) {
                scroll.post(new Runnable() {
                    @Override public void run() { scroll.scrollTo(0, sy2); }
                });
            }
        }

        void renderContainer(JSONArray items, int depth) {
            if (items == null) return;
            for (int i = 0; i < items.length(); i++) {
                String e = items.optString(i, "");
                if (e.startsWith("p:")) {
                    if (mode == MODE_ADD) addPluginRow(e.substring(2), depth);
                    // DEST 模式只选分组，不渲染插件
                } else if (e.startsWith("g:")) {
                    String gid = e.substring(2);
                    if (mode == MODE_ADD && gid.equals(intoGid)) continue; // 排除自己子树（防环）
                    JSONObject g = WorkbenchData.findGroup(groups, gid);
                    if (g == null) continue;
                    addGroupRow(g, depth);
                }
            }
        }

        LinearLayout baseRow(int depth) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(52));
            row.setPadding(dp(4), dp(4), dp(4), dp(4));
            row.setBackground(ThemeTint.touchBg(pal));
            // 每层嵌套一根竖线（嵌套几层就几根），表示「这行属于上面的某个分组」
            if (depth > 0) {
                int unit = dp(18);
                int lw = Math.max(1, dp(1.5f));
                int guide = pal.dark ? 0x55FFFFFF : 0x33000000;
                for (int i = 0; i < depth; i++) {
                    View line = new View(act);
                    line.setBackgroundColor(guide);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            lw, ViewGroup.LayoutParams.MATCH_PARENT);
                    lp.leftMargin = (unit - lw) / 2;
                    lp.rightMargin = unit - lw - lp.leftMargin;
                    row.addView(line, lp);
                }
            }
            return row;
        }

        LinearLayout.LayoutParams cbLp() {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
            lp.rightMargin = dp(10);
            return lp;
        }

        TextView checkbox(boolean on) {
            TextView box = new TextView(act);
            box.setText(on ? "✓" : "");
            box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            box.setTextColor(pal.onPrimary);
            box.setGravity(Gravity.CENTER);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            if (on) {
                gd.setColor(pal.primary);
            } else {
                gd.setColor(Color.TRANSPARENT);
                gd.setStroke(Math.max(1, dp(2)), pal.primary);
            }
            box.setBackground(gd);
            return box;
        }

        String displayName(String id) {
            String cn = WorkbenchData.customName(cfg, id);
            if (cn != null && !cn.isEmpty()) return cn;
            String t = PanelI18n.pick(schemaOf(id), "title", null);
            if (t != null && !t.isEmpty()) return t;
            PluginStore.Meta m = metaOf(id);
            if (m != null && m.label != null && !m.label.isEmpty()) return m.label;
            return id;
        }

        PluginStore.Meta metaOf(String id) {
            if (metaCache.containsKey(id)) return metaCache.get(id);
            PluginStore.Meta m = PluginStore.meta(act, id);
            metaCache.put(id, m);
            return m;
        }

        JSONObject schemaOf(String id) {
            if (schemaCache.containsKey(id)) return schemaCache.get(id);
            JSONObject o = null;
            String s = PluginStore.readPanelSchema(act, id);
            if (s != null) {
                try { o = new JSONObject(s); } catch (Throwable ignored) {}
            }
            schemaCache.put(id, o);
            return o;
        }

        void addPluginRow(final String id, int depth) {
            final String key = "p:" + id;
            LinearLayout row = baseRow(depth);
            if (selectionMode) row.addView(checkbox(selected.contains(key)), cbLp());

            ImageView iv = new ImageView(act);
            Drawable d = PluginStore.loadIcon(act, id);
            if (d != null) {
                iv.setImageDrawable(d);
                iv.setBackground(ThemeTint.ovalFilled(pal.primary));
            } else {
                ThemeTint.avatar(iv, R.drawable.ic_plugin_24, pal);
            }
            row.addView(iv, new LinearLayout.LayoutParams(dp(34), dp(34)));

            TextView name = tv(displayName(id), 14, R.color.txt);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = dp(12);
            row.addView(name, nlp);

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (selectionMode) toggleSelect(key);
                }
            });
            listBox.addView(row);
        }

        void addGroupRow(final JSONObject g, final int depth) {
            final String gid = g.optString("id");
            final String key = "g:" + gid;

            LinearLayout row = baseRow(depth);
            boolean showCheck = (mode == MODE_DEST) || selectionMode;
            if (showCheck) row.addView(checkbox(selected.contains(key)), cbLp());

            ImageView iv = new ImageView(act);
            ThemeTint.avatar(iv, R.drawable.ic_group_24, pal);
            row.addView(iv, new LinearLayout.LayoutParams(dp(34), dp(34)));

            TextView name = tv(g.optString("name", act.getString(R.string.group_default)), 14, R.color.txt);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = dp(12);
            row.addView(name, nlp);

            TextView cnt = tv(act.getString(R.string.group_plugin_count,
                    WorkbenchData.groupPluginIds(g).size()), 12, R.color.sub);
            cnt.setPadding(dp(6), 0, dp(4), 0);
            row.addView(cnt);

            final boolean exp = expanded.contains(gid);
            ImageView chev = new ImageView(act);
            chev.setImageResource(R.drawable.ic_chevron_right_24);
            chev.setColorFilter(pal.primary);
            chev.setPadding(dp(6), dp(6), dp(6), dp(6));
            chev.setRotation(exp ? 90f : 0f);
            chev.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { toggleExpand(gid); }
            });
            row.addView(chev, new LinearLayout.LayoutParams(dp(36), dp(36)));

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (mode == MODE_DEST) selectSingle(key);
                    else if (selectionMode) toggleSelect(key);
                    else toggleExpand(gid);
                }
            });
            listBox.addView(row);

            if (exp) renderContainer(WorkbenchData.groupItems(g), depth + 1);
        }

        void addRootRow() {
            final String key = "root";
            LinearLayout row = baseRow(0);
            row.addView(checkbox(selected.contains(key)), cbLp());
            ImageView iv = new ImageView(act);
            ThemeTint.avatar(iv, R.drawable.ic_group_24, pal);
            row.addView(iv, new LinearLayout.LayoutParams(dp(34), dp(34)));
            TextView name = tv(act.getString(R.string.move_to_root), 14, R.color.txt);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = dp(12);
            row.addView(name, nlp);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectSingle(key); }
            });
            listBox.addView(row);
        }

        // ------------------------------------------------------------ actions

        void toggleExpand(String gid) {
            if (expanded.contains(gid)) expanded.remove(gid); else expanded.add(gid);
            rebuild();
        }

        /**
         * 勾选联动（只单向）：
         *  - 勾分组 → 组内的插件 + 嵌套子组全部勾上；取消分组 → 一起取消
         *  - 取消某个插件 → 它的祖先分组跟着取消
         *  - 手动把组内插件全部勾上 → 不会自动勾上分组
         */
        void toggleSelect(String key) {
            boolean was = selected.contains(key);
            if (key.startsWith("g:")) {
                if (was) deselectKey(key); else selectKey(key);
            } else {
                if (was) {
                    selected.remove(key);
                    deselectAncestors(key);
                } else {
                    selected.add(key);
                }
            }
            rebuild();
        }

        void selectKey(String key) {
            selected.add(key);
            if (key.startsWith("g:")) {
                List<String> ds = new ArrayList<String>();
                collectDescendants(key.substring(2), ds);
                for (String d : ds) selected.add(d);
            }
        }

        void deselectKey(String key) {
            selected.remove(key);
            if (key.startsWith("g:")) {
                List<String> ds = new ArrayList<String>();
                collectDescendants(key.substring(2), ds);
                for (String d : ds) selected.remove(d);
            }
            deselectAncestors(key);
        }

        void deselectAncestors(String key) {
            String p = parentKey.get(key);
            int guard = 0;
            while (p != null && guard++ < 64) {
                selected.remove(p);
                p = parentKey.get(p);
            }
        }

        /** 兜底：任何被勾上的分组，其子孙必须也是勾上的。 */
        void normalizeSelected() {
            for (String k : new ArrayList<String>(selected)) {
                if (!k.startsWith("g:")) continue;
                List<String> ds = new ArrayList<String>();
                collectDescendants(k.substring(2), ds);
                for (String d : ds) selected.add(d);
            }
        }

        void selectSingle(String key) {
            selected.clear();
            selected.add(key);
            rebuild();
        }

        void toggleAll() {
            boolean all = !selectable.isEmpty() && selected.containsAll(selectable);
            selected.clear();
            if (!all) selected.addAll(selectable);
            rebuild();
        }

        void invert() {
            for (String k : selectable) {
                if (selected.contains(k)) selected.remove(k); else selected.add(k);
            }
            normalizeSelected();
            rebuild();
        }

        void confirm() {
            dialog.dismiss();
            if (cb == null) return;
            // 选中了分组就把它的子孙折掉（否则父组 + 子插件一起交给调用方会重复搬动）
            List<String> out = new ArrayList<String>();
            for (String k : selected) {
                boolean covered = false;
                String p = parentKey.get(k);
                int guard = 0;
                while (p != null && guard++ < 64) {
                    if (selected.contains(p)) { covered = true; break; }
                    p = parentKey.get(p);
                }
                if (!covered) out.add(k);
            }
            cb.onPick(out);
        }
    }
}