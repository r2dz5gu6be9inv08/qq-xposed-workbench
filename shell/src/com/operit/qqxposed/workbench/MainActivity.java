package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.operit.qqxposed.api.Api;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 工作台首页：插件 + 分组（分组点击进入 GroupActivity）。 */
public class MainActivity extends ThemedActivity {

    private static final int REQ_PICK = 1001;

    private TextView statusTitle, statusMeta, statInstalled, statEnabled, statLogs, logText,
            selCount, selRename, emptyPlugins;
    private ImageView chooseBtn;
    private View statusCard, statusDot, selectionBar;
    private ReorderLayout rootList;

    private final Set<String> selected = new LinkedHashSet<String>();
    private boolean selectionMode;
    private JSONObject cfg;
    private final List<String> enabled = new ArrayList<String>();
    private final Map<String, PluginStore.Meta> metas = new HashMap<String, PluginStore.Meta>();
    private final Map<String, JSONObject> schemaCache = new HashMap<String, JSONObject>();
    private String[] pluginIds = new String[0];
    private String allLogs = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // 存储权限：文件通道 /sdcard/qqxw 必需（重装 APK 后 pm grant 会被重置成未授予 → 会一直显示「未激活」）
        if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1001);
        }

        statusCard = findViewById(R.id.statusCard);
        statusDot = findViewById(R.id.statusDot);
        statusTitle = findViewById(R.id.statusTitle);
        statusMeta = findViewById(R.id.statusMeta);
        statInstalled = findViewById(R.id.statInstalled);
        statEnabled = findViewById(R.id.statEnabled);
        statLogs = findViewById(R.id.statLogs);
        logText = findViewById(R.id.logText);
        chooseBtn = findViewById(R.id.chooseBtn);
        selCount = findViewById(R.id.selCount);
        selRename = findViewById(R.id.selRename);
        emptyPlugins = findViewById(R.id.emptyPlugins);
        selectionBar = findViewById(R.id.selectionBar);
        rootList = findViewById(R.id.rootList);

        statusCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });

        chooseBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectionMode) exitSelection();
                else enterSelection(null);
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
        selRename.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { renameSelectedGroup(); }
        });
        findViewById(R.id.selMove).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { moveSelected(); }
        });
        findViewById(R.id.selDelete).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { deleteSelected(); }
        });

        findViewById(R.id.btnLogsAll).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showLogs(); }
        });
        findViewById(R.id.btnImportBig).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickApk(); }
        });
        findViewById(R.id.btnNewGroup).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { newGroup(); }
        });
        rootList.setOnOrderChangedListener(new ReorderLayout.OnOrderChangedListener() {
            @Override public void onOrderChanged() {
                List<String> order = new ArrayList<String>();
                for (int i = 0; i < rootList.getChildCount(); i++) {
                    Object tag = rootList.getChildAt(i).getTag();
                    if (tag != null) order.add(String.valueOf(tag));
                }
                try {
                    JSONArray r = new JSONArray();
                    for (String s : order) r.put(s);
                    cfg.put("root", r);
                    WorkbenchData.save(MainActivity.this, cfg);
                } catch (Throwable ignored) {
                }
            }
        });

        reload();
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
        statusTicker.postDelayed(statusTickerRun, 200L);
    }

    @Override
    protected void onPause() {
        super.onPause();
        statusTicker.removeCallbacks(statusTickerRun);
    }

    /** 每 1 秒只刷 hero 状态（实时跟 QQ 心跳，不重建列表）。 */
    private final android.os.Handler statusTicker = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable statusTickerRun = new Runnable() {
        @Override public void run() {
            updateRuntimeStatus();
            statusTicker.postDelayed(this, 200L);
        }
    };

    private void updateRuntimeStatus() {
        RuntimeInfo.Snapshot runtime = RuntimeInfo.read(this);
        boolean runtimeActive = runtime.isActive();
        TargetSummary target = readTargetSummary();
        String currentTargetVersion = runtimeActive && !TextUtils.isEmpty(runtime.targetVersion)
                ? runtime.targetVersion : target.version;
        statusTitle.setText(runtimeActive ? getString(R.string.status_active) : getString(R.string.status_inactive));
        statusDot.setBackgroundResource(runtimeActive ? R.drawable.bg_dot_on : R.drawable.bg_dot_off);
        String version = TextUtils.isEmpty(currentTargetVersion) ? "" : " " + currentTargetVersion;
        String meta = "QQ" + version;
        if (runtimeActive) {
            String fw = shortFramework(runtime.framework);
            if (!fw.isEmpty()) meta = fw + " · " + meta;
        }
        statusMeta.setText(meta);
    }

    // ------------------------------------------------------------ data

    private void reload() {
        pluginIds = PluginStore.listIds(this);
        cfg = WorkbenchData.cfg(this);
        WorkbenchData.normalize(cfg, pluginIds);
        WorkbenchData.save(this, cfg);

        enabled.clear();
        enabled.addAll(WorkbenchData.enabled(cfg));
        metas.clear();
        schemaCache.clear();
        int installed = 0;
        for (String id : pluginIds) {
            PluginStore.Meta m = PluginStore.meta(this, id);
            metas.put(id, m);
            if (m != null) installed++;
        }

        updateRuntimeStatus();
        statInstalled.setText(String.valueOf(installed));
        statEnabled.setText(String.valueOf(enabled.size()));

        // 清理无效选择
        if (!selected.isEmpty()) {
            Set<String> alive = new HashSet<String>();
            for (String k : allKeys()) alive.add(k);
            selected.retainAll(alive);
        }

        buildList();
        updateSelectionBar();

        allLogs = readLogs();
        statLogs.setText(String.valueOf(countLines(allLogs)));
        logText.setText(lastLines(allLogs, 3));
        if (logText.getText().length() == 0) logText.setText(R.string.logs_empty);
    }

    private static String safe(String value, String fallback) {
        return TextUtils.isEmpty(value) ? fallback : value;
    }

    private static String shortFramework(String framework) {
        if (TextUtils.isEmpty(framework)) return "";
        int cut = framework.indexOf(" / ");
        return (cut > 0 ? framework.substring(0, cut) : framework).trim();
    }

    private TargetSummary readTargetSummary() {
        TargetSummary result = new TargetSummary();
        try {
            PackageManager pm = getPackageManager();
            PackageInfo pi = pm.getPackageInfo(XposedEntry.QQ_PKG, 0);
            result.version = TextUtils.isEmpty(pi.versionName) ? "" : pi.versionName;
            if (pi.applicationInfo != null) {
                CharSequence appLabel = pm.getApplicationLabel(pi.applicationInfo);
                if (appLabel != null && appLabel.length() > 0) result.label = appLabel.toString();
            }
        } catch (Throwable ignored) {
            result.version = "";
        }
        return result;
    }

    private static final class TargetSummary {
        String label = "QQ";
        String version = "";
    }

    private Set<String> allKeys() {
        Set<String> keys = new LinkedHashSet<String>();
        JSONArray root = WorkbenchData.root(cfg);
        for (int i = 0; i < root.length(); i++) {
            String e = root.optString(i, "");
            if (e.startsWith("p:") || e.startsWith("g:")) keys.add(e);
        }
        return keys;
    }

    private String displayName(String id, PluginStore.Meta m) {
        String c = WorkbenchData.customName(cfg, id);
        if (c != null && !c.isEmpty()) return c;
        if (m != null && m.label != null && !m.label.isEmpty()) return m.label;
        return id;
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

    // ------------------------------------------------------------ list

    private void buildList() {
        rootList.removeAllViews();
        JSONArray root = WorkbenchData.root(cfg);
        int shown = 0;
        for (int i = 0; i < root.length(); i++) {
            String e = root.optString(i, "");
            if (e.startsWith("p:")) {
                String id = e.substring(2);
                PluginStore.Meta m = metas.get(id);
                if (m == null) continue;
                rootList.addView(buildPluginRow(id, m));
                shown++;
            } else if (e.startsWith("g:")) {
                JSONObject g = WorkbenchData.findGroup(WorkbenchData.groups(cfg), e.substring(2));
                if (g == null) continue;
                rootList.addView(buildGroupRow(g));
                shown++;
            }
        }
        if (rootList.getChildCount() > 0) {
            View last = rootList.getChildAt(rootList.getChildCount() - 1);
            View pd = last.findViewById(R.id.pluginDivider);
            if (pd != null) pd.setVisibility(View.GONE);
            View gd = last.findViewById(R.id.groupDivider);
            if (gd != null) gd.setVisibility(View.GONE);
        }
        rootList.setVisibility(shown == 0 ? View.GONE : View.VISIBLE);
        emptyPlugins.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
    }

    private View buildPluginRow(final String id, final PluginStore.Meta m) {
        LayoutInflater inf = LayoutInflater.from(this);
        final View row = inf.inflate(R.layout.item_plugin, rootList, false);
        row.setTag("p:" + id);

        final String label = displayName(id, m);
        ThemeManager.Palette pal = ThemeManager.palette(this);
        row.setBackground(ThemeTint.rowBackground(this, pal));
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

        final SharedPreferences p = SharePrefs.of(this, "plugin_" + id);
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
                if (its != null) {
                    for (int i = 0; i < its.length(); i++) {
                        JSONObject t = its.optJSONObject(i);
                        if (t != null && (quickType.equals(t.optString("type"))
                            || ("progress".equals(quickType) && "slider".equals(t.optString("type"))))) { qItem = t; break; }
                    }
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
                    new AlertDialog.Builder(MainActivity.this)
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
                    setEnabledState(id, isChecked);
                }
            });
        }

        ThemeTint.apply(row, pal);
        if (btn.getVisibility() == View.VISIBLE) ThemeTint.primaryButton(btn, pal);
        rootList.attachHandle(handle, row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectionMode) {
                    toggleSelect("p:" + id);
                    return;
                }
                PluginPanelDialog.show(MainActivity.this, id, new Runnable() {
                    @Override public void run() { reload(); }
                });
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (selectionMode) { toggleSelect("p:" + id); return true; }
                ActionSheet.show(MainActivity.this, label,
                        ActionSheet.Item.of(getString(R.string.act_rename), new Runnable() {
                            @Override public void run() { renamePlugin(id, label); }
                        }),
                        ActionSheet.Item.of(getString(R.string.act_move_group), new Runnable() {
                            @Override public void run() { chooseGroupFor(id); }
                        }),
                        ActionSheet.Item.danger(getString(R.string.act_delete), new Runnable() {
                            @Override public void run() { deletePluginFromSheet(id, label); }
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

    private View buildGroupRow(final JSONObject g) {
        final String gid = g.optString("id");
        LayoutInflater inf = LayoutInflater.from(this);
        final View row = inf.inflate(R.layout.item_group, rootList, false);
        row.setTag("g:" + gid);

        ThemeTint.avatar((ImageView) row.findViewById(R.id.groupIcon),
                R.drawable.ic_group_24, ThemeManager.palette(this));
        TextView handle = row.findViewById(R.id.groupHandle);
        TextView name = row.findViewById(R.id.groupName);
        TextView desc = row.findViewById(R.id.groupDesc);
        View arrow = row.findViewById(R.id.groupArrow);
        TextView check = row.findViewById(R.id.groupCheck);

        name.setText(g.optString("name", getString(R.string.group_default)));
        desc.setText(getString(R.string.group_plugin_count, WorkbenchData.groupPlugins(g).length()));

        if (selectionMode) {
            arrow.setVisibility(View.GONE);
            check.setVisibility(View.VISIBLE);
            check.setText(selected.contains("g:" + gid) ? "✓" : "○");
        }

        rootList.attachHandle(handle, row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectionMode) {
                    toggleSelect("g:" + gid);
                    return;
                }
                Intent i = new Intent(MainActivity.this, GroupActivity.class);
                i.putExtra("gid", gid);
                startActivity(i);
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (selectionMode) { toggleSelect("g:" + gid); return true; }
                ActionSheet.show(MainActivity.this, g.optString("name", getString(R.string.group_default)),
                        ActionSheet.Item.of(getString(R.string.act_rename), new Runnable() {
                            @Override public void run() { renameGroup(gid); }
                        }),
                        ActionSheet.Item.danger(getString(R.string.act_delete), new Runnable() {
                            @Override public void run() { confirmDeleteGroup(gid); }
                        }));
                return true;
            }
        });
        return row;
    }

    // ------------------------------------------------------------ selection

    private void enterSelection(String key) {
        selectionMode = true;
        selected.clear();
        if (key != null) selected.add(key);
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
        rootList.setDragEnabled(!selectionMode);
        View del = findViewById(R.id.selDelete);
        del.setEnabled(!selected.isEmpty());
        del.setAlpha(selected.isEmpty() ? 0.4f : 1f);

        // 多选操作按选中的东西来：插件才有启用/停用/移动，单个分组才有重命名
        int nPlugin = 0, nGroup = 0;
        for (String k : selected) {
            if (k.startsWith("p:")) nPlugin++;
            else if (k.startsWith("g:")) nGroup++;
        }
        boolean hasPlugin = nPlugin > 0;
        findViewById(R.id.selEnable).setVisibility(hasPlugin ? View.VISIBLE : View.GONE);
        findViewById(R.id.selDisable).setVisibility(hasPlugin ? View.VISIBLE : View.GONE);
        findViewById(R.id.selMove).setVisibility(hasPlugin ? View.VISIBLE : View.GONE);
        selRename.setVisibility(nGroup == 1 && nPlugin == 0 ? View.VISIBLE : View.GONE);
    }

    private void renameSelectedGroup() {
        String gid = null;
        for (String k : selected) {
            if (k.startsWith("g:")) { gid = k.substring(2); break; }
        }
        if (gid != null) renameGroup(gid);
    }

    private void renamePlugin(final String id, final String curLabel) {
        final EditText et = new EditText(this);
        et.setText(curLabel);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_rename)
                .setView(et)
                .setPositiveButton(R.string.act_save, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        JSONObject c = WorkbenchData.cfg(MainActivity.this);
                        WorkbenchData.setCustomName(c, id, et.getText().toString());
                        WorkbenchData.save(MainActivity.this, c);
                        reload();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null).show();
        ThemeTint.tintDialog(dlg, this);
    }

    /** 单删：移入 .trash + 弹轻提示，撤销可还原。 */
    private void deletePluginFromSheet(final String id, final String label) {
        cfg = WorkbenchData.cfg(this);
        Undo.prepare();
        String snapshot = cfg.toString();
        Undo.trashPlugin(this, id);
        deletePluginInternal(id);
        applyDelete(snapshot, getString(R.string.deleted_item, label));
    }

    /** 删除落地：保存 + 刷新 + 轻提示（撤销恢复 cfg 快照与 APK）。 */
    private void applyDelete(final String snapshot, String message) {
        WorkbenchData.save(this, cfg);
        exitSelection();
        reload();
        Snack.show(this, message, getString(R.string.act_undo), new Runnable() {
            @Override public void run() {
                Undo.restore();
                try {
                    cfg = new JSONObject(snapshot);
                } catch (Throwable t) {
                    cfg = WorkbenchData.cfg(MainActivity.this);
                }
                WorkbenchData.save(MainActivity.this, cfg);
                reload();
            }
        });
        Undo.scheduleCommit(5000);
    }

    /** 长按插件 → 移入分组：选一个分组。 */
    private void chooseGroupFor(final String id) {
        cfg = WorkbenchData.cfg(this);
        JSONArray groups = WorkbenchData.groups(cfg);
        final List<String> names = new ArrayList<String>();
        final List<String> ids = new ArrayList<String>();
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.optJSONObject(i);
            if (g == null) continue;
            names.add(g.optString("name", getString(R.string.group_default)));
            ids.add(g.optString("id"));
        }
        if (ids.isEmpty()) {
            toast(getString(R.string.toast_no_group));
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.act_move_group)
                .setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        movePluginToGroup(id, ids.get(which));
                    }
                }).show();
    }

    private void movePluginToGroup(String id, String gid) {
        cfg = WorkbenchData.cfg(this);
        JSONArray root = WorkbenchData.root(cfg);
        JSONArray groups = WorkbenchData.groups(cfg);
        removeIdFromContainers(root, groups, id);
        JSONObject g = WorkbenchData.findGroup(groups, gid);
        if (g != null) WorkbenchData.groupPlugins(g).put(id);
        WorkbenchData.save(this, cfg);
        reload();
    }

    private void renameGroup(final String gid) {
        JSONObject g = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
        if (g == null) return;
        final EditText et = new EditText(this);
        et.setText(g.optString("name", ""));
        new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_rename_group)
                .setView(et)
                .setPositiveButton(R.string.act_save, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        JSONObject c = WorkbenchData.cfg(MainActivity.this);
                        JSONObject gg = WorkbenchData.findGroup(WorkbenchData.groups(c), gid);
                        if (gg != null) {
                            String name = et.getText().toString().trim();
                            if (name.isEmpty()) name = getString(R.string.group_default);
                            try { gg.put("name", name); } catch (Throwable ignored) {}
                            WorkbenchData.save(MainActivity.this, c);
                        }
                        reload();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null).show();
    }

    private void confirmDeleteGroup(final String gid) {
        cfg = WorkbenchData.cfg(this);
        JSONObject g = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
        final String gname = g == null ? getString(R.string.group_default)
                : g.optString("name", getString(R.string.group_default));
        Undo.prepare();
        String snapshot = cfg.toString();
        JSONArray groups = WorkbenchData.groups(cfg);
        JSONArray root = WorkbenchData.root(cfg);
        JSONObject gg = WorkbenchData.findGroup(groups, gid);
        if (gg != null) {
            JSONArray ps = WorkbenchData.groupPlugins(gg);
            for (int i = 0; i < ps.length(); i++) {
                String pid = ps.optString(i, "");
                if (!pid.isEmpty()) root.put("p:" + pid);
            }
        }
        for (int i = root.length() - 1; i >= 0; i--) {
            if (("g:" + gid).equals(root.optString(i, ""))) root.remove(i);
        }
        deleteGroupInternal(groups, gid);
        applyDelete(snapshot, getString(R.string.deleted_group, gname));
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

    private void invertSelection() {
        Set<String> keys = allKeys();
        for (String k : keys) {
            if (selected.contains(k)) selected.remove(k);
            else selected.add(k);
        }
        refreshSelectionUi();
    }

    private void setSelectedEnabled(boolean on) {
        if (selected.isEmpty()) return;
        List<String> en = WorkbenchData.enabled(cfg);
        for (String k : selected) {
            if (!k.startsWith("p:")) continue;
            String id = k.substring(2);
            if (on) {
                if (!en.contains(id)) en.add(id);
            } else {
                en.remove(id);
            }
        }
        WorkbenchData.setEnabled(cfg, en);
        WorkbenchData.save(this, cfg);
        reload();
    }

    private void moveSelected() {
        final List<String> ids = new ArrayList<String>();
        for (String k : selected) if (k.startsWith("p:")) ids.add(k.substring(2));
        if (ids.isEmpty()) {
            toast(getString(R.string.toast_pick_plugin));
            return;
        }
        JSONArray groups = WorkbenchData.groups(cfg);
        final List<String> destNames = new ArrayList<String>();
        final List<String> destIds = new ArrayList<String>();
        destNames.add(getString(R.string.move_to_root));
        destIds.add("");
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.optJSONObject(i);
            if (g == null) continue;
            destNames.add(g.optString("name", getString(R.string.group_default)));
            destIds.add(g.optString("id"));
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_move_to)
                .setItems(destNames.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String dest = destIds.get(which);
                        JSONArray root = WorkbenchData.root(cfg);
                        for (String id : ids) {
                            removeIdFromContainers(root, WorkbenchData.groups(cfg), id);
                        }
                        if (!dest.isEmpty()) {
                            JSONObject g = WorkbenchData.findGroup(WorkbenchData.groups(cfg), dest);
                            if (g != null) {
                                JSONArray ps = WorkbenchData.groupPlugins(g);
                                for (String id : ids) ps.put(id);
                            }
                        } else {
                            for (String id : ids) root.put("p:" + id);
                        }
                        WorkbenchData.save(MainActivity.this, cfg);
                        exitSelection();
                        reload();
                    }
                }).show();
    }

    private static void removeIdFromContainers(JSONArray root, JSONArray groups, String id) {
        for (int i = root.length() - 1; i >= 0; i--) {
            if (("p:" + id).equals(root.optString(i, ""))) root.remove(i);
        }
        for (int gi = 0; gi < groups.length(); gi++) {
            JSONObject g = groups.optJSONObject(gi);
            if (g == null) continue;
            JSONArray ps = WorkbenchData.groupPlugins(g);
            for (int i = ps.length() - 1; i >= 0; i--) {
                if (id.equals(ps.optString(i, ""))) ps.remove(i);
            }
        }
    }

    private void deleteSelected() {
        if (selected.isEmpty()) return;
        cfg = WorkbenchData.cfg(this);
        Undo.prepare();
        String snapshot = cfg.toString();
        int count = selected.size();
        JSONArray groups = WorkbenchData.groups(cfg);
        for (String k : new ArrayList<String>(selected)) {
            if (k.startsWith("p:")) {
                String id = k.substring(2);
                Undo.trashPlugin(this, id);
                deletePluginInternal(id);
            } else if (k.startsWith("g:")) {
                deleteGroupInternal(groups, k.substring(2));
            }
        }
        applyDelete(snapshot, getString(R.string.deleted_count, count));
    }

    private void deletePluginInternal(String id) {
        List<String> en = WorkbenchData.enabled(cfg);
        en.remove(id);
        WorkbenchData.setEnabled(cfg, en);
        JSONArray root = WorkbenchData.root(cfg);
        JSONArray groups = WorkbenchData.groups(cfg);
        removeIdFromContainers(root, groups, id);
        JSONObject names = cfg.optJSONObject("names");
        if (names != null) names.remove(id);
    }

    private static void deleteGroupInternal(JSONArray groups, String gid) {
        JSONObject g = WorkbenchData.findGroup(groups, gid);
        if (g == null) return;
        JSONArray ps = WorkbenchData.groupPlugins(g);
        // 解散：插件回到根
        for (int i = 0; i < ps.length(); i++) {
            String id = ps.optString(i, "");
            if (!id.isEmpty()) {
                // root 由调用方在 reload normalize 时补；这里先标记
            }
        }
        for (int i = groups.length() - 1; i >= 0; i--) {
            JSONObject gg = groups.optJSONObject(i);
            if (gg != null && gid.equals(gg.optString("id"))) groups.remove(i);
        }
    }

    private void newGroup() {
        final EditText et = new EditText(this);
        et.setHint(R.string.hint_group_name);
        new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_new_group)
                .setView(et)
                .setPositiveButton(R.string.act_create, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String name = et.getText().toString().trim();
                        if (name.isEmpty()) name = getString(R.string.group_new_default);
                        String gid = WorkbenchData.newGroupId();
                        JSONArray groups = WorkbenchData.groups(cfg);
                        JSONObject g = new JSONObject();
                        try {
                            g.put("id", gid);
                            g.put("name", name);
                            g.put("plugins", new JSONArray());
                            groups.put(g);
                            WorkbenchData.root(cfg).put("g:" + gid);
                            WorkbenchData.save(MainActivity.this, cfg);
                        } catch (Throwable ignored) {}
                        reload();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null)
                .show();
    }

    // ------------------------------------------------------------ enabled

    private void setEnabledState(String id, boolean on) {
        List<String> en = WorkbenchData.enabled(cfg);
        if (on) {
            if (!en.contains(id)) en.add(id);
        } else {
            en.remove(id);
        }
        WorkbenchData.setEnabled(cfg, en);
        WorkbenchData.save(this, cfg);
        enabled.clear();
        enabled.addAll(en);
        statEnabled.setText(String.valueOf(en.size()));
    }

    // ------------------------------------------------------------ 日志

    private String readLogs() {
        try {
            File f = new File(getFilesDir(), "logs.txt");
            if (!f.exists()) return "";
            byte[] all = PluginStore.readAll(f);
            int n = Math.min(all.length, 200 * 1024); // 取最新的尾部
            return new String(all, all.length - n, n, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    private static int countLines(String s) {
        if (s == null || s.isEmpty()) return 0;
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') n++;
        return (s.charAt(s.length() - 1) == '\n') ? n : n + 1;
    }

    private static String lastLines(String s, int k) {
        if (s == null || s.isEmpty()) return "";
        String[] lines = s.split("\n");
        int from = Math.max(0, lines.length - k);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.length; i++) {
            if (lines[i].isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(lines[i]);
        }
        return sb.toString();
    }

    private void showLogs() {
        TextView tv = new TextView(this);
        tv.setText(allLogs.isEmpty() ? getString(R.string.logs_empty) : allLogs);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(getResources().getColor(R.color.logText));
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad, pad, pad);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(R.string.logs_title)
                .setView(sv)
                .setPositiveButton(R.string.act_close, null)
                .show();
    }

    // ------------------------------------------------------------ import

    private void pickApk() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_PICK);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        importApk(data.getData());
    }

    private void importApk(Uri uri) {
        File tmp = new File(getCacheDir(), "import.tmp.apk");
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(tmp)) {
            if (in == null) { toast(getString(R.string.import_read_fail)); return; }
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Throwable t) {
            toast(getString(R.string.import_read_fail_msg, String.valueOf(t)));
            return;
        }
        try {
            PackageManager pm = getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(tmp.getAbsolutePath(), PackageManager.GET_META_DATA);
            Bundle md = (pi == null || pi.applicationInfo == null) ? null : pi.applicationInfo.metaData;
            if (md == null || !"true".equals(String.valueOf(md.get("qxw-plugin")))) {
                toast(getString(R.string.import_not_plugin)); tmp.delete(); return;
            }
            String id = md.getString(Api.META_ID);
            String entry = md.getString(Api.META_ENTRY);
            Object api = md.get(Api.META_API_VERSION);
            if (!PluginStore.validId(id) || TextUtils.isEmpty(entry) || api == null) {
                toast(getString(R.string.import_meta_incomplete)); tmp.delete(); return;
            }
            if (!Api.compatible(String.valueOf(api))) {
                toast(getString(R.string.import_api_mismatch, String.valueOf(api))); tmp.delete(); return;
            }
            File dst = PluginStore.apkFile(this, id);
            if (dst.getParentFile() != null) dst.getParentFile().mkdirs();
            if (!tmp.renameTo(dst)) {
                try (FileInputStream fin = new FileInputStream(tmp);
                     FileOutputStream fout = new FileOutputStream(dst)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = fin.read(buf)) > 0) fout.write(buf, 0, n);
                }
                tmp.delete();
            }
            toast(getString(R.string.import_ok, id));
            // 导入即启用（面板里的启用开关已移除）
            try {
                JSONObject c = WorkbenchData.cfg(this);
                List<String> en = WorkbenchData.enabled(c);
                if (!en.contains(id)) en.add(id);
                WorkbenchData.setEnabled(c, en);
                WorkbenchData.save(this, c);
            } catch (Throwable ignored) {}
            PluginStore.syncShare(this);   // 新插件 APK 同步到 /sdcard/qqxw/plugins
            reload();
        } catch (Throwable t) {
            toast(getString(R.string.import_fail, String.valueOf(t)));
        }
    }

    // ------------------------------------------------------------ util

    private static String firstChar(String s) {
        if (s == null || s.isEmpty()) return "?";
        return s.substring(0, 1);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}