package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 分组页：显示组内插件 + 子分组（可嵌套），支持拖动排序、多选（启用/停用/移出/删除）、添加（FAB 弹 picker）、子分组长按改名/删除。 */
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
    private View selectionBar, fabAdd;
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
        fabAdd = findViewById(R.id.fabAdd);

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
        fabAdd.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { addItems(); }
        });

        groupList.setOnOrderChangedListener(new ReorderLayout.OnOrderChangedListener() {
            @Override public void onOrderChanged() {
                if (group == null) return;
                JSONArray arr = new JSONArray();
                for (int i = 0; i < groupList.getChildCount(); i++) {
                    Object tag = groupList.getChildAt(i).getTag();
                    if (tag != null) arr.put(String.valueOf(tag));
                }
                try {
                    group.put("items", arr);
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

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PluginImport.REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        String imported = PluginImport.importFromUri(this, data.getData());
        reload();
        // 导入成功 → 重新打开 picker，新插件已经在根级列表里，直接勾选添加
        if (imported != null) addItems();
    }

    private void reload() {
        String[] ids = PluginStore.listIds(this);
        cfg = WorkbenchData.cfg(this);
        WorkbenchData.normalize(cfg, ids);
        WorkbenchData.save(this, cfg);
        JSONArray groups = WorkbenchData.groups(cfg);
        group = WorkbenchData.findGroup(groups, gid);
        if (group == null) { finish(); return; }
        enabled.clear();
        enabled.addAll(WorkbenchData.enabled(cfg));
        metas.clear();
        schemaCache.clear();
        for (String id : ids) metas.put(id, PluginStore.meta(this, id));

        groupTitle.setText(group.optString("name", getString(R.string.group_default)));
        buildList();
        updateSelectionBar();
    }

    private Set<String> allKeys() {
        Set<String> s = new LinkedHashSet<String>();
        JSONArray ps = WorkbenchData.groupItems(group);
        for (int i = 0; i < ps.length(); i++) {
            String e = ps.optString(i, "");
            if (e.startsWith("p:") || e.startsWith("g:")) s.add(e);
        }
        return s;
    }

    private void buildList() {
        groupList.removeAllViews();
        JSONArray ps = WorkbenchData.groupItems(group);
        int shown = 0;
        JSONArray groups = WorkbenchData.groups(cfg);
        for (int i = 0; i < ps.length(); i++) {
            String e = ps.optString(i, "");
            if (e.startsWith("p:")) {
                String id = e.substring(2);
                PluginStore.Meta m = metas.get(id);
                if (m == null) continue;
                groupList.addView(buildRow(id, m));
                shown++;
            } else if (e.startsWith("g:")) {
                JSONObject g = WorkbenchData.findGroup(groups, e.substring(2));
                if (g == null) continue;
                groupList.addView(buildSubGroupRow(g));
                shown++;
            }
        }
        if (groupList.getChildCount() > 0) {
            View last = groupList.getChildAt(groupList.getChildCount() - 1);
            View pd = last.findViewById(R.id.pluginDivider);
            if (pd != null) pd.setVisibility(View.GONE);
            View gd = last.findViewById(R.id.groupDivider);
            if (gd != null) gd.setVisibility(View.GONE);
        }
        groupList.setVisibility(shown == 0 ? View.GONE : View.VISIBLE);
        groupEmpty.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
    }

    /** 子分组行：点进去下一层分组；长按改名 / 移出 / 删除（与主列表分组行一致）。 */
    private View buildSubGroupRow(final JSONObject g) {
        final String sgid = g.optString("id");
        LayoutInflater inf = LayoutInflater.from(this);
        final View row = inf.inflate(R.layout.item_group, groupList, false);
        row.setTag("g:" + sgid);

        ThemeManager.Palette pal = ThemeManager.palette(this);
        ThemeTint.avatar((ImageView) row.findViewById(R.id.groupIcon), R.drawable.ic_group_24, pal);
        TextView handle = row.findViewById(R.id.groupHandle);
        TextView name = row.findViewById(R.id.groupName);
        TextView desc = row.findViewById(R.id.groupDesc);
        View arrow = row.findViewById(R.id.groupArrow);
        TextView check = row.findViewById(R.id.groupCheck);

        name.setText(g.optString("name", getString(R.string.group_default)));
        desc.setText(getString(R.string.group_plugin_count, WorkbenchData.groupPluginIds(g).size()));

        if (selectionMode) {
            arrow.setVisibility(View.GONE);
            check.setVisibility(View.VISIBLE);
            check.setText(selected.contains("g:" + sgid) ? "✓" : "○");
        }

        ThemeTint.apply(row, pal);
        groupList.attachHandle(handle, row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectionMode) { toggleSelect("g:" + sgid); return; }
                Intent i = new Intent(GroupActivity.this, GroupActivity.class);
                i.putExtra("gid", sgid);
                startActivity(i);
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (selectionMode) { toggleSelect("g:" + sgid); return true; }
                ActionSheet.show(GroupActivity.this, g.optString("name", getString(R.string.group_default)),
                        ActionSheet.Item.of(getString(R.string.act_rename), new Runnable() {
                            @Override public void run() { renameGroup(sgid, g.optString("name", "")); }
                        }),
                        ActionSheet.Item.of(getString(R.string.act_remove_group), new Runnable() {
                            @Override public void run() { removeKeyFromGroup("g:" + sgid); }
                        }),
                        ActionSheet.Item.danger(getString(R.string.act_delete), new Runnable() {
                            @Override public void run() { confirmDeleteGroup(sgid); }
                        }));
                return true;
            }
        });
        return row;
    }

    private View buildRow(final String id, final PluginStore.Meta m) {
        LayoutInflater inf = LayoutInflater.from(this);
        final View row = inf.inflate(R.layout.item_plugin, groupList, false);
        row.setTag("p:" + id);
        ThemeManager.Palette pal = ThemeManager.palette(this);
        row.setBackground(ThemeTint.rowBackground(this, pal));

        JSONObject schema = schemaOf(id);
        String label0 = WorkbenchData.customName(cfg, id);
        if (label0 == null || label0.isEmpty()) {
            // 面板 schema 的 title 支持多语言对象 → 名字随设置里的语言切换
            label0 = PanelI18n.pick(schema, "title", null);
        }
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
        String compatNote = QqCompat.unverifiedNote(this, m);
        if (compatNote == null) {
            desc.setVisibility(View.GONE);
        } else {
            desc.setVisibility(View.VISIBLE);
            desc.setText(compatNote);
            desc.setTextColor(getResources().getColor(R.color.danger));
        }

        final SharedPreferences p = SharePrefs.of(this, "plugin_" + id);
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
            check.setText(selected.contains("p:" + id) ? "✓" : "○");
        } else if ("button".equals(quickType) && qItem != null) {
            sw.setVisibility(View.GONE);
            btn.setVisibility(View.VISIBLE);
            final String k = qItem.optString("key", "quick");
            btn.setText(PanelI18n.pick(qItem, "label", getString(R.string.plugin_btn_run)));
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
            // options 支持 {"value":..,"label":{语言表}}：values 存 prefs，labels 只用于显示
            final List<String> optVals = new ArrayList<String>();
            final List<String> optLabs = new ArrayList<String>();
            PanelI18n.parseOptions(opts, optVals, optLabs);
            final String def = PanelI18n.resolve(it.opt("default"),
                    optVals.isEmpty() ? "" : optVals.get(0));
            opt.setText(PanelI18n.labelOf(p.getString(k, def), optVals, optLabs));
            opt.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (optVals.isEmpty()) return;
                    final String cur = p.getString(k, def);
                    int idx = optVals.indexOf(cur);
                    if (idx < 0) idx = 0;
                    new AlertDialog.Builder(GroupActivity.this)
                            .setTitle(PanelI18n.pick(it, "label", k))
                            .setSingleChoiceItems(optLabs.toArray(new String[0]), idx,
                                    new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int which) {
                                            p.edit().putString(k, optVals.get(which)).apply();
                                            opt.setText(optLabs.get(which));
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
                if (selectionMode) { toggleSelect("p:" + id); return; }
                PluginPanelDialog.show(GroupActivity.this, id, new Runnable() {
                    @Override public void run() { reload(); }
                });
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (selectionMode) { toggleSelect("p:" + id); return true; }
                ActionSheet.show(GroupActivity.this, label,
                        ActionSheet.Item.of(getString(R.string.act_rename), new Runnable() {
                            @Override public void run() { renamePlugin(id, label); }
                        }),
                        ActionSheet.Item.of(getString(R.string.act_remove_group), new Runnable() {
                            @Override public void run() { removeKeyFromGroup("p:" + id); }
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

    private void toggleSelect(String key) {
        if (selected.contains(key)) selected.remove(key);
        else selected.add(key);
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

        int nPlugin = 0;
        for (String k : selected) if (k.startsWith("p:")) nPlugin++;
        boolean hasPlugin = nPlugin > 0;
        findViewById(R.id.selEnable).setVisibility(hasPlugin ? View.VISIBLE : View.GONE);
        findViewById(R.id.selDisable).setVisibility(hasPlugin ? View.VISIBLE : View.GONE);

        View del = findViewById(R.id.selDelete);
        del.setEnabled(!selected.isEmpty());
        del.setAlpha(selected.isEmpty() ? 0.4f : 1f);
        View rem = findViewById(R.id.selRemove);
        rem.setEnabled(!selected.isEmpty());
        rem.setAlpha(selected.isEmpty() ? 0.4f : 1f);

        if (fabAdd != null) fabAdd.setVisibility(selectionMode ? View.GONE : View.VISIBLE);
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

    private void renameGroup(final String targetGid, final String curName) {
        final EditText et = new EditText(this);
        et.setText(curName);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_rename)
                .setView(et)
                .setPositiveButton(R.string.act_save, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        JSONObject c = WorkbenchData.cfg(GroupActivity.this);
                        JSONObject gg = WorkbenchData.findGroup(WorkbenchData.groups(c), targetGid);
                        if (gg != null) {
                            String name = et.getText().toString().trim();
                            if (name.isEmpty()) name = getString(R.string.group_default);
                            try { gg.put("name", name); } catch (Throwable ignored) {}
                            WorkbenchData.save(GroupActivity.this, c);
                        }
                        reload();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null).show();
        ThemeTint.tintDialog(dlg, this);
    }

    private void confirmDeletePlugin(final String id) {
        selected.clear();
        selected.add("p:" + id);
        deleteSelected(); // 自带确认框，不再弹两次
    }

    private void confirmDeleteGroup(final String sgid) {
        selected.clear();
        selected.add("g:" + sgid);
        deleteSelected();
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

    /** 把一条（p: / g:）从本组 items 移出，回到根级（主列表）。 */
    private void removeKeyFromGroup(String key) {
        cfg = WorkbenchData.cfg(this);
        group = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
        if (group == null) return;
        final String snapshot = cfg.toString();
        JSONArray ps = WorkbenchData.groupItems(group);
        for (int i = ps.length() - 1; i >= 0; i--) {
            if (key.equals(ps.optString(i, ""))) ps.remove(i);
        }
        WorkbenchData.root(cfg).put(key);
        WorkbenchData.save(this, cfg);
        reload();
        showUndoSnack(getString(R.string.snack_removed_count, 1), snapshot);
    }

    /** 轻提示 + 撤销：恢复 cfg 快照并刷新。 */
    private void showUndoSnack(String message, final String snapshot) {
        Snack.show(this, message, getString(R.string.act_undo), new Runnable() {
            @Override public void run() {
                try {
                    cfg = new JSONObject(snapshot);
                } catch (Throwable t) {
                    cfg = WorkbenchData.cfg(GroupActivity.this);
                }
                WorkbenchData.save(GroupActivity.this, cfg);
                reload();
            }
        });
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
        for (String key : selected) {
            if (!key.startsWith("p:")) continue;
            String id = key.substring(2);
            if (on) { if (!en.contains(id)) en.add(id); }
            else en.remove(id);
        }
        WorkbenchData.setEnabled(cfg, en);
        WorkbenchData.save(this, cfg);
        reload();
    }

    private void removeSelectedFromGroup() {
        if (selected.isEmpty()) return;
        cfg = WorkbenchData.cfg(this);
        group = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
        if (group == null) { finish(); return; }
        final String snapshot = cfg.toString();
        final int count = selected.size();
        JSONArray ps = WorkbenchData.groupItems(group);
        JSONArray root = WorkbenchData.root(cfg);
        for (int i = ps.length() - 1; i >= 0; i--) {
            if (selected.contains(ps.optString(i, ""))) ps.remove(i);
        }
        for (String key : selected) root.put(key);
        WorkbenchData.save(this, cfg);
        exitSelection();
        reload();
        showUndoSnack(getString(R.string.snack_removed_count, count), snapshot);
    }

    private void deleteSelected() {
        if (selected.isEmpty()) return;
        cfg = WorkbenchData.cfg(this);
        group = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
        if (group == null) { finish(); return; }
        Undo.prepare();
        final String snapshot = cfg.toString();
        int count = selected.size();
        JSONArray ps = WorkbenchData.groupItems(group);
        JSONArray groups = WorkbenchData.groups(cfg);
        JSONArray root = WorkbenchData.root(cfg);
        List<String> en = WorkbenchData.enabled(cfg);
        for (String key : new ArrayList<String>(selected)) {
            if (key.startsWith("p:")) {
                String id = key.substring(2);
                Undo.trashPlugin(this, id);
                en.remove(id);
                for (int i = ps.length() - 1; i >= 0; i--) {
                    if (key.equals(ps.optString(i, ""))) ps.remove(i);
                }
                for (int i = root.length() - 1; i >= 0; i--) {
                    if (key.equals(root.optString(i, ""))) root.remove(i);
                }
                JSONObject names = cfg.optJSONObject("names");
                if (names != null) names.remove(id);
            } else if (key.startsWith("g:")) {
                String sgid = key.substring(2);
                for (int i = ps.length() - 1; i >= 0; i--) {
                    if (key.equals(ps.optString(i, ""))) ps.remove(i);
                }
                deleteGroupInternal(groups, sgid);
            }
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

    private static void deleteGroupInternal(JSONArray groups, String sgid) {
        for (int i = groups.length() - 1; i >= 0; i--) {
            JSONObject gg = groups.optJSONObject(i);
            if (gg != null && sgid.equals(gg.optString("id"))) groups.remove(i);
        }
    }

    // ------------------------------------------------------------ add (FAB → picker)

    private void addItems() {
        cfg = WorkbenchData.cfg(this);
        if (WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid) == null) { finish(); return; }
        GroupPickerDialog.showAdd(this, getString(R.string.dlg_add_plugin), gid,
                new GroupPickerDialog.OnPick() {
                    @Override public void onPick(List<String> keys) {
                        if (keys == null || keys.isEmpty()) return;
                        cfg = WorkbenchData.cfg(GroupActivity.this);
                        JSONObject g = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
                        if (g == null) { finish(); return; }
                        final String snapshot = cfg.toString();
                        JSONArray allGroups = WorkbenchData.groups(cfg);
                        JSONArray root = WorkbenchData.root(cfg);
                        JSONArray its = WorkbenchData.groupItems(g);
                        int added = 0;
                        for (String key : keys) {
                            // 防环：如果本组 gid 是候选分组 cg 的子孙（或相同），把 cg 加进来会成环 → 跳过
                            if (key.startsWith("g:")) {
                                String cg = key.substring(2);
                                if (WorkbenchData.isSelfOrDescendant(cfg, gid, cg)) continue;
                            }
                            removeKeyFromAllContainers(root, allGroups, key);
                            its.put(key);
                            added++;
                        }
                        WorkbenchData.save(GroupActivity.this, cfg);
                        reload();
                        if (added > 0) showUndoSnack(getString(R.string.snack_added_count, added), snapshot);
                    }
                },
                new GroupPickerDialog.OnImport() {
                    @Override public void onImport() { PluginImport.start(GroupActivity.this); }
                });
    }

    private static void removeKeyFromAllContainers(JSONArray root, JSONArray groups, String key) {
        for (int i = root.length() - 1; i >= 0; i--) {
            if (key.equals(root.optString(i, ""))) root.remove(i);
        }
        for (int gi = 0; gi < groups.length(); gi++) {
            JSONObject g = groups.optJSONObject(gi);
            if (g == null) continue;
            JSONArray its = WorkbenchData.groupItems(g);
            for (int i = its.length() - 1; i >= 0; i--) {
                if (key.equals(its.optString(i, ""))) its.remove(i);
            }
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}