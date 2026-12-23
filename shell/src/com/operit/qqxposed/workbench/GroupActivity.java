package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 分组页：显示组内插件，支持拖动排序、多选（启用/停用/移出/删除）、添加插件、重命名、删组。 */
public class GroupActivity extends ThemedActivity {

    private String gid;
    private JSONObject cfg;
    private JSONObject group;
    private final List<String> enabled = new ArrayList<String>();
    private final Map<String, PluginStore.Meta> metas = new HashMap<String, PluginStore.Meta>();
    private final Map<String, JSONObject> schemaCache = new HashMap<String, JSONObject>();
    private final Set<String> selected = new LinkedHashSet<String>();
    private boolean selectionMode;

    private TextView groupTitle, selCount, groupEmpty;
    private ImageView chooseBtn;
    private View selectionBar;
    private ReorderLayout groupList;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_group);
        gid = getIntent().getStringExtra("gid");

        groupTitle = findViewById(R.id.groupTitle);
        chooseBtn = findViewById(R.id.groupChooseBtn);
        selCount = findViewById(R.id.selCount);
        groupEmpty = findViewById(R.id.groupEmpty);
        selectionBar = findViewById(R.id.selectionBar);
        groupList = findViewById(R.id.groupList);

        findViewById(R.id.backBtn).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        chooseBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectionMode) exitSelection(); else enterSelection();
            }
        });
        findViewById(R.id.selAll).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleSelectAll(); }
        });
        findViewById(R.id.selInvert).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { invertSelection(); }
        });
        findViewById(R.id.selEnable).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setSelectedEnabled(true); }
        });
        findViewById(R.id.selDisable).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setSelectedEnabled(false); }
        });
        findViewById(R.id.selRemove).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { removeSelectedFromGroup(); }
        });
        findViewById(R.id.selDelete).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { deleteSelected(); }
        });
        findViewById(R.id.btnRename).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { renameGroup(); }
        });
        findViewById(R.id.btnAdd).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { addPlugins(); }
        });
        findViewById(R.id.btnDeleteGroup).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { deleteGroup(); }
        });

        groupList.setOnOrderChangedListener(new ReorderLayout.OnOrderChangedListener() {
            @Override public void onOrderChanged() {
                if (group == null) return;
                JSONArray arr = new JSONArray();
                for (int i = 0; i < groupList.getChildCount(); i++) {
                    Object tag = groupList.getChildAt(i).getTag();
                    if (tag != null) arr.put(String.valueOf(tag).substring(2));
                }
                try {
                    group.put("plugins", arr);
                    WorkbenchData.save(GroupActivity.this, cfg);
                } catch (Throwable ignored) {}
            }
        });

        reload();
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        cfg = WorkbenchData.cfg(this);
        JSONArray groups = WorkbenchData.groups(cfg);
        group = WorkbenchData.findGroup(groups, gid);
        if (group == null) { finish(); return; }
        enabled.clear();
        enabled.addAll(WorkbenchData.enabled(cfg));
        metas.clear();
        schemaCache.clear();
        String[] ids = PluginStore.listIds(this);
        for (String id : ids) metas.put(id, PluginStore.meta(this, id));

        groupTitle.setText(group.optString("name", getString(R.string.group_default)));
        buildList();
        updateSelectionBar();
    }

    private Set<String> allKeys() {
        Set<String> s = new LinkedHashSet<String>();
        JSONArray ps = WorkbenchData.groupPlugins(group);
        for (int i = 0; i < ps.length(); i++) {
            String id = ps.optString(i, "");
            if (!id.isEmpty()) s.add(id);
        }
        return s;
    }

    private void buildList() {
        groupList.removeAllViews();
        JSONArray ps = WorkbenchData.groupPlugins(group);
        int shown = 0;
        for (int i = 0; i < ps.length(); i++) {
            String id = ps.optString(i, "");
            PluginStore.Meta m = metas.get(id);
            if (m == null) continue;
            groupList.addView(buildRow(id, m));
            shown++;
        }
        if (groupList.getChildCount() > 0) {
            View last = groupList.getChildAt(groupList.getChildCount() - 1);
            View pd = last.findViewById(R.id.pluginDivider);
            if (pd != null) pd.setVisibility(View.GONE);
        }
        groupList.setVisibility(shown == 0 ? View.GONE : View.VISIBLE);
        groupEmpty.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
    }

    private View buildRow(final String id, final PluginStore.Meta m) {
        LayoutInflater inf = LayoutInflater.from(this);
        final View row = inf.inflate(R.layout.item_plugin, groupList, false);
        row.setTag("p:" + id);
        ThemeManager.Palette pal = ThemeManager.palette(this);
        row.setBackground(ThemeTint.rowBackground(this, pal));

        String label0 = WorkbenchData.customName(cfg, id);
        if (label0 == null || label0.isEmpty()) {
            label0 = (m.label != null && !m.label.isEmpty()) ? m.label : id;
        }
        final String label = label0;
        TextView handle = row.findViewById(R.id.pluginHandle);
        ImageView icon = row.findViewById(R.id.pluginIcon);
        TextView name = row.findViewById(R.id.pluginName);
        TextView desc = row.findViewById(R.id.pluginDesc);
        final QSwitch sw = row.findViewById(R.id.pluginSwitch);
        final SeekBar slider = row.findViewById(R.id.pluginSlider);
        TextView btn = row.findViewById(R.id.pluginBtn);
        final TextView opt = row.findViewById(R.id.pluginOption);
        final TextView check = row.findViewById(R.id.pluginCheck);

        android.graphics.drawable.Drawable pluginIcon = PluginStore.loadIcon(this, id);
        if (pluginIcon != null) {
            icon.setImageDrawable(pluginIcon);
            icon.setBackground(ThemeTint.ovalFilled(pal.primary));
        } else {
            ThemeTint.avatar(icon, R.drawable.ic_plugin_24, pal);
        }
        name.setText(label);
        desc.setVisibility(View.GONE);

        final SharedPreferences p = getSharedPreferences("plugin_" + id, MODE_PRIVATE);
        JSONObject schema = schemaOf(id);
        String quickType = "switch";
        JSONObject qItem = null;
        if (schema != null) {
            Object q = schema.opt("quick");
            if (q instanceof JSONObject) {
                quickType = ((JSONObject) q).optString("type", "switch");
                String k = ((JSONObject) q).optString("key", "");
                if (!k.isEmpty()) qItem = findSchemaItem(schema, k);
            } else if (q instanceof String) {
                quickType = (String) q;
            }
            if (qItem == null) {
                JSONArray its = schema.optJSONArray("items");
                if (its != null) for (int i = 0; i < its.length(); i++) {
                    JSONObject t = its.optJSONObject(i);
                    if (t != null && (quickType.equals(t.optString("type"))
                            || ("progress".equals(quickType) && "slider".equals(t.optString("type"))))) { qItem = t; break; }
                }
            }
        }

        if (selectionMode) {
            sw.setVisibility(View.GONE);
            slider.setVisibility(View.GONE);
            btn.setVisibility(View.GONE);
            opt.setVisibility(View.GONE);
            check.setVisibility(View.VISIBLE);
            check.setText(selected.contains(id) ? "✓" : "○");
        } else if ("button".equals(quickType) && qItem != null) {
            sw.setVisibility(View.GONE);
            btn.setVisibility(View.VISIBLE);
            final String k = qItem.optString("key", "quick");
            btn.setText(qItem.optString("label", getString(R.string.plugin_btn_run)));
            btn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    PluginPanelDialog.trigger(v, p, id, k);
                }
            });
        } else if ("options".equals(quickType) && qItem != null) {
            sw.setVisibility(View.GONE);
            opt.setVisibility(View.VISIBLE);
            final JSONObject it = qItem;
            final JSONArray opts = it.optJSONArray("options");
            final String k = it.optString("key", "quick");
            final String def = it.optString("default", "");
            opt.setText(p.getString(k, def));
            opt.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (opts == null) return;
                    final List<String> list = new ArrayList<String>();
                    for (int i = 0; i < opts.length(); i++) list.add(opts.optString(i));
                    final String cur = p.getString(k, def);
                    int idx = list.indexOf(cur);
                    if (idx < 0) idx = 0;
                    new AlertDialog.Builder(GroupActivity.this)
                            .setTitle(it.optString("label", k))
                            .setSingleChoiceItems(list.toArray(new String[0]), idx,
                                    new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int which) {
                                            p.edit().putString(k, list.get(which)).apply();
                                            opt.setText(list.get(which));
                                            d.dismiss();
                                        }
                                    }).show();
                }
            });
        } else if (("slider".equals(quickType) || "progress".equals(quickType)) && qItem != null) {
            sw.setVisibility(View.GONE);
            slider.setVisibility(View.VISIBLE);
            final JSONObject it = qItem;
            final String k = it.optString("key", "quick");
            final int min = it.optInt("min", 0);
            int max = it.optInt("max", 100);
            int step = Math.max(1, it.optInt("step", 1));
            int def = it.optInt("default", min);
            slider.setMax(Math.max(1, (max - min) / step));
            int cur = def;
            try { cur = Integer.parseInt(p.getString(k, String.valueOf(def))); } catch (Throwable ignored) {}
            if (cur < min) cur = min;
            if (cur > max) cur = max;
            slider.setProgress((cur - min) / step);
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {}
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {
                    int step2 = Math.max(1, it.optInt("step", 1));
                    p.edit().putString(k, String.valueOf(min + s.getProgress() * step2)).apply();
                }
            });
        } else {
            sw.setChecked(enabled.contains(id), false);
            sw.setOnCheckedChangeListener(new QSwitch.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(QSwitch v, boolean isChecked) {
                    List<String> en = WorkbenchData.enabled(cfg);
                    if (isChecked) {
                        if (!en.contains(id)) en.add(id);
                    } else {
                        en.remove(id);
                    }
                    WorkbenchData.setEnabled(cfg, en);
                    WorkbenchData.save(GroupActivity.this, cfg);
                    enabled.clear();
                    enabled.addAll(en);
                }
            });
        }

        ThemeTint.apply(row, pal);
        if (btn.getVisibility() == View.VISIBLE) ThemeTint.primaryButton(btn, pal);
        groupList.attachHandle(handle, row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectionMode) { toggleSelect(id); return; }
                PluginPanelDialog.show(GroupActivity.this, id, new Runnable() {
                    @Override public void run() { reload(); }
                });
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (selectionMode) { toggleSelect(id); return true; }
                ActionSheet.show(GroupActivity.this, label,
                        ActionSheet.Item.of(getString(R.string.act_rename), new Runnable() {
                            @Override public void run() { renamePlugin(id, label); }
                        }),
                        ActionSheet.Item.of(getString(R.string.act_remove_group), new Runnable() {
                            @Override public void run() { removeFromGroup(id); }
                        }),
                        ActionSheet.Item.danger(getString(R.string.act_delete), new Runnable() {
                            @Override public void run() { confirmDeletePlugin(id); }
                        }));
                return true;
            }
        });
        return row;
    }

    private static JSONObject findSchemaItem(JSONObject schema, String key) {
        JSONArray items = schema.optJSONArray("items");
        if (items == null) return null;
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it != null && key.equals(it.optString("key"))) return it;
        }
        return null;
    }

    private JSONObject schemaOf(String id) {
        if (schemaCache.containsKey(id)) return schemaCache.get(id);
        JSONObject o = null;
        String s = PluginStore.readPanelSchema(this, id);
        if (s != null) {
            try { o = new JSONObject(s); } catch (Throwable ignored) {}
        }
        schemaCache.put(id, o);
        return o;
    }

    // ------------------------------------------------------------ selection

    private void enterSelection() {
        selectionMode = true;
        selected.clear();
        refreshSelectionUi();
    }

    @Override
    public void onBackPressed() {
        if (selectionMode) exitSelection(); // 返回键先退出多选
        else super.onBackPressed();
    }

    private void exitSelection() {
        selectionMode = false;
        selected.clear();
        refreshSelectionUi();
    }

    private void toggleSelect(String id) {
        if (selected.contains(id)) selected.remove(id);
        else selected.add(id);
        refreshSelectionUi();
    }

    private void refreshSelectionUi() {
        buildList();
        updateSelectionBar();
    }

    private void updateSelectionBar() {
        selectionBar.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        ThemeManager.Palette pal = ThemeManager.palette(this);
        chooseBtn.setBackground(selectionMode
                ? ThemeTint.ovalFilled(pal.primary) : ThemeTint.selectRing(this, pal));
        chooseBtn.setColorFilter(selectionMode ? pal.onPrimary : pal.primary);
        selCount.setText(getString(R.string.sel_count, selected.size()));
        Set<String> keys = allKeys();
        boolean allSelected = !keys.isEmpty() && selected.containsAll(keys);
        ((TextView) findViewById(R.id.selAll)).setText(allSelected ? R.string.sel_none : R.string.sel_all);
        groupList.setDragEnabled(!selectionMode);
        View del = findViewById(R.id.selDelete);
        del.setEnabled(!selected.isEmpty());
        del.setAlpha(selected.isEmpty() ? 0.4f : 1f);
    }

    private void renamePlugin(final String id, final String curLabel) {
        final EditText et = new EditText(this);
        et.setText(curLabel);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_rename)
                .setView(et)
                .setPositiveButton(R.string.act_save, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        JSONObject c = WorkbenchData.cfg(GroupActivity.this);
                        WorkbenchData.setCustomName(c, id, et.getText().toString());
                        WorkbenchData.save(GroupActivity.this, c);
                        reload();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null).show();
        ThemeTint.tintDialog(dlg, this);
    }

    private void confirmDeletePlugin(final String id) {
        selected.clear();
        selected.add(id);
        deleteSelected(); // 自带确认框，不再弹两次
    }

    private void toggleSelectAll() {
        Set<String> keys = allKeys();
        if (!keys.isEmpty() && selected.containsAll(keys)) {
            selected.clear();
        } else {
            selected.clear();
            selected.addAll(keys);
        }
        refreshSelectionUi();
    }

    /** 长按插件 → 移出分组：回到主列表（根级）。 */
    private void removeFromGroup(String id) {
        cfg = WorkbenchData.cfg(this);
        group = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
        if (group == null) return;
        JSONArray ps = WorkbenchData.groupPlugins(group);
        for (int i = ps.length() - 1; i >= 0; i--) {
            if (id.equals(ps.optString(i, ""))) ps.remove(i);
        }
        WorkbenchData.root(cfg).put("p:" + id);
        WorkbenchData.save(this, cfg);
        reload();
    }

    private void invertSelection() {
        for (String k : allKeys()) {
            if (selected.contains(k)) selected.remove(k);
            else selected.add(k);
        }
        refreshSelectionUi();
    }

    private void setSelectedEnabled(boolean on) {
        List<String> en = WorkbenchData.enabled(cfg);
        for (String id : selected) {
            if (on) { if (!en.contains(id)) en.add(id); }
            else en.remove(id);
        }
        WorkbenchData.setEnabled(cfg, en);
        WorkbenchData.save(this, cfg);
        reload();
    }

    private void removeSelectedFromGroup() {
        if (selected.isEmpty()) return;
        JSONArray ps = WorkbenchData.groupPlugins(group);
        for (int i = ps.length() - 1; i >= 0; i--) {
            if (selected.contains(ps.optString(i, ""))) ps.remove(i);
        }
        JSONArray root = WorkbenchData.root(cfg);
        for (String id : selected) root.put("p:" + id);
        WorkbenchData.save(this, cfg);
        exitSelection();
        reload();
    }

    private void deleteSelected() {
        if (selected.isEmpty()) return;
        cfg = WorkbenchData.cfg(this);
        group = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
        if (group == null) { finish(); return; }
        Undo.prepare();
        final String snapshot = cfg.toString();
        int count = selected.size();
        JSONArray ps = WorkbenchData.groupPlugins(group);
        List<String> en = WorkbenchData.enabled(cfg);
        for (String id : new ArrayList<String>(selected)) {
            Undo.trashPlugin(this, id);
            en.remove(id);
            for (int i = ps.length() - 1; i >= 0; i--) {
                if (id.equals(ps.optString(i, ""))) ps.remove(i);
            }
            JSONArray root = WorkbenchData.root(cfg);
            for (int i = root.length() - 1; i >= 0; i--) {
                if (("p:" + id).equals(root.optString(i, ""))) root.remove(i);
            }
            JSONObject names = cfg.optJSONObject("names");
            if (names != null) names.remove(id);
        }
        WorkbenchData.setEnabled(cfg, en);
        WorkbenchData.save(this, cfg);
        exitSelection();
        reload();
        Snack.show(this, getString(R.string.deleted_plugins_count, count), getString(R.string.act_undo), new Runnable() {
            @Override public void run() {
                Undo.restore();
                try {
                    cfg = new JSONObject(snapshot);
                } catch (Throwable t) {
                    cfg = WorkbenchData.cfg(GroupActivity.this);
                }
                WorkbenchData.save(GroupActivity.this, cfg);
                reload();
            }
        });
        Undo.scheduleCommit(5000);
    }

    private void addPlugins() {
        JSONArray groups = WorkbenchData.groups(cfg);
        JSONArray inGroup = WorkbenchData.groupPlugins(group);
        final List<String> candidates = new ArrayList<String>();
        final List<String> labels = new ArrayList<String>();
        for (String id : PluginStore.listIds(this)) {
            boolean present = false;
            for (int i = 0; i < inGroup.length(); i++) if (id.equals(inGroup.optString(i))) present = true;
            if (present) continue;
            candidates.add(id);
            PluginStore.Meta m = metas.get(id);
            String l = WorkbenchData.customName(cfg, id);
            if (l == null) l = (m != null && m.label != null && !m.label.isEmpty()) ? m.label : id;
            labels.add(l + "  (" + id + ")");
        }
        if (candidates.isEmpty()) { toast(getString(R.string.toast_no_plugin_to_add)); return; }
        new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_add_plugin)
                .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String id = candidates.get(which);
                        JSONArray root = WorkbenchData.root(cfg);
                        for (int i = root.length() - 1; i >= 0; i--) {
                            if (("p:" + id).equals(root.optString(i, ""))) root.remove(i);
                        }
                        JSONArray gs = WorkbenchData.groups(cfg);
                        for (int gi = 0; gi < gs.length(); gi++) {
                            JSONObject gg = gs.optJSONObject(gi);
                            if (gg == null) continue;
                            JSONArray gp = WorkbenchData.groupPlugins(gg);
                            for (int i = gp.length() - 1; i >= 0; i--) {
                                if (id.equals(gp.optString(i, ""))) gp.remove(i);
                            }
                        }
                        WorkbenchData.groupPlugins(group).put(id);
                        WorkbenchData.save(GroupActivity.this, cfg);
                        reload();
                    }
                }).show();
    }

    private void renameGroup() {
        final EditText et = new EditText(this);
        et.setText(group.optString("name", ""));
        new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_rename)
                .setView(et)
                .setPositiveButton(R.string.act_save, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String name = et.getText().toString().trim();
                        if (name.isEmpty()) name = getString(R.string.group_default);
                        try { group.put("name", name); } catch (Throwable ignored) {}
                        WorkbenchData.save(GroupActivity.this, cfg);
                        reload();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null).show();
    }

    private void deleteGroup() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_delete_group)
                .setMessage(getString(R.string.msg_delete_group, group.optString("name", "")))
                .setPositiveButton(R.string.act_delete, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        JSONArray groups = WorkbenchData.groups(cfg);
                        for (int i = groups.length() - 1; i >= 0; i--) {
                            JSONObject gg = groups.optJSONObject(i);
                            if (gg != null && gid.equals(gg.optString("id"))) groups.remove(i);
                        }
                        JSONArray root = WorkbenchData.root(cfg);
                        for (int i = root.length() - 1; i >= 0; i--) {
                            if (("g:" + gid).equals(root.optString(i, ""))) root.remove(i);
                        }
                        WorkbenchData.save(GroupActivity.this, cfg);
                        finish();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null).show();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}