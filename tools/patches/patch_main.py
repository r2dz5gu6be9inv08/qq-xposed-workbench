# -*- coding: utf-8 -*-
import io, sys
f = 'shell/src/com/operit/qqxposed/workbench/MainActivity.java'
s = io.open(f, encoding='utf-8').read()

def rep(a, b):
    global s
    if a not in s:
        print('NOT FOUND: ' + a[:80].replace('\n', '\\n'))
        sys.exit(1)
    s = s.replace(a, b)

rep('''    @Override
    protected void onResume() {
        super.onResume();
        if (ThemeManager.consumeDirty()) {
            recreate();
            return;
        }
        reload();
    }''', '''    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }''')

rep('statusTitle.setText(runtimeActive ? "模块已激活" : "模块未激活");',
    'statusTitle.setText(runtimeActive ? getString(R.string.status_active) : getString(R.string.status_inactive));')
rep('if (logText.getText().length() == 0) logText.setText("暂无日志");',
    'if (logText.getText().length() == 0) logText.setText(R.string.logs_empty);')

rep('''        TextView handle = row.findViewById(R.id.pluginHandle);
        TextView icon = row.findViewById(R.id.pluginIcon);''',
    '''        ThemeManager.Palette pal = ThemeManager.palette(this);
        row.setBackground(ThemeTint.rowBackground(this, pal));
        TextView handle = row.findViewById(R.id.pluginHandle);
        ImageView icon = row.findViewById(R.id.pluginIcon);''')

rep('''        android.graphics.drawable.Drawable pluginIcon = PluginStore.loadIcon(this, id);
        if (pluginIcon != null) {
            icon.setText("");
            icon.setBackground(pluginIcon);
        } else {
            icon.setText("插件");
            icon.setBackgroundResource(R.drawable.bg_avatar_plugin);
        }
        name.setText(label);
        desc.setText(TextUtils.isEmpty(m.testedTargetVersion)
                ? "插件 API v" + (m.api == null ? "?" : m.api)
                : "适配 QQ " + m.testedTargetVersion);''',
    '''        android.graphics.drawable.Drawable pluginIcon = PluginStore.loadIcon(this, id);
        if (pluginIcon != null) {
            icon.setImageDrawable(pluginIcon);
            icon.setBackground(ThemeTint.ovalFilled(pal.primary));
        } else {
            ThemeTint.avatar(icon, R.drawable.ic_plugin_24, pal);
        }
        name.setText(label);
        desc.setVisibility(View.GONE);''')

rep('btn.setText(qItem.optString("label", "执行"));',
    'btn.setText(qItem.optString("label", getString(R.string.plugin_btn_run)));')

rep('''        rootList.attachHandle(handle, row);''',
    '''        ThemeTint.apply(row, pal);
        if (btn.getVisibility() == View.VISIBLE) ThemeTint.primaryButton(btn, pal);
        rootList.attachHandle(handle, row);''')

rep('''                        ActionSheet.Item.of("重命名", new Runnable() {
                            @Override public void run() { renamePlugin(id, label); }
                        }),
                        ActionSheet.Item.of("移入分组", new Runnable() {
                            @Override public void run() { chooseGroupFor(id); }
                        }),
                        ActionSheet.Item.danger("删除", new Runnable() {''',
    '''                        ActionSheet.Item.of(getString(R.string.act_rename), new Runnable() {
                            @Override public void run() { renamePlugin(id, label); }
                        }),
                        ActionSheet.Item.of(getString(R.string.act_move_group), new Runnable() {
                            @Override public void run() { chooseGroupFor(id); }
                        }),
                        ActionSheet.Item.danger(getString(R.string.act_delete), new Runnable() {''')

rep('''        TextView handle = row.findViewById(R.id.groupHandle);
        TextView name = row.findViewById(R.id.groupName);''',
    '''        ThemeTint.avatar((ImageView) row.findViewById(R.id.groupIcon),
                R.drawable.ic_group_24, ThemeManager.palette(this));
        TextView handle = row.findViewById(R.id.groupHandle);
        TextView name = row.findViewById(R.id.groupName);''')

rep('''        name.setText(g.optString("name", "分组"));
        desc.setText(WorkbenchData.groupPlugins(g).length() + " 个插件");''',
    '''        name.setText(g.optString("name", getString(R.string.group_default)));
        desc.setText(getString(R.string.group_plugin_count, WorkbenchData.groupPlugins(g).length()));''')

rep('''                ActionSheet.show(MainActivity.this, g.optString("name", "分组"),
                        ActionSheet.Item.of("重命名", new Runnable() {
                            @Override public void run() { renameGroup(gid); }
                        }),
                        ActionSheet.Item.danger("删除", new Runnable() {''',
    '''                ActionSheet.show(MainActivity.this, g.optString("name", getString(R.string.group_default)),
                        ActionSheet.Item.of(getString(R.string.act_rename), new Runnable() {
                            @Override public void run() { renameGroup(gid); }
                        }),
                        ActionSheet.Item.danger(getString(R.string.act_delete), new Runnable() {''')

rep('''        chooseBtn.setBackgroundResource(selectionMode
                ? R.drawable.bg_select_circle_on : R.drawable.bg_select_circle);
        chooseBtn.setColorFilter(getResources().getColor(
                selectionMode ? R.color.onPrimary : R.color.primary));
        selCount.setText("已选 " + selected.size() + " 项");''',
    '''        ThemeManager.Palette pal = ThemeManager.palette(this);
        chooseBtn.setBackground(selectionMode
                ? ThemeTint.ovalFilled(pal.primary) : ThemeTint.selectRing(this, pal));
        chooseBtn.setColorFilter(selectionMode ? pal.onPrimary : pal.primary);
        selCount.setText(getString(R.string.sel_count, selected.size()));''')

rep('((TextView) findViewById(R.id.selAll)).setText(allSelected ? "全不选" : "全选");',
    '((TextView) findViewById(R.id.selAll)).setText(allSelected ? R.string.sel_none : R.string.sel_all);')

rep('''        new AlertDialog.Builder(this)
                .setTitle("重命名")
                .setView(et)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        JSONObject c = WorkbenchData.cfg(MainActivity.this);
                        WorkbenchData.setCustomName(c, id, et.getText().toString());
                        WorkbenchData.save(MainActivity.this, c);
                        reload();
                    }
                })
                .setNegativeButton("取消", null).show();''',
    '''        AlertDialog dlg = new AlertDialog.Builder(this)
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
        ThemeTint.tintDialog(dlg, this);''')

rep('applyDelete(snapshot, "已删除「" + label + "」");',
    'applyDelete(snapshot, getString(R.string.deleted_item, label));')

rep('Snack.show(this, message, "撤销", new Runnable() {',
    'Snack.show(this, message, getString(R.string.act_undo), new Runnable() {')

rep('''            names.add(g.optString("name", "分组"));
            ids.add(g.optString("id"));
        }
        if (ids.isEmpty()) {
            toast("暂无分组，先新建分组");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("移入分组")''',
    '''            names.add(g.optString("name", getString(R.string.group_default)));
            ids.add(g.optString("id"));
        }
        if (ids.isEmpty()) {
            toast(getString(R.string.toast_no_group));
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.act_move_group)''')

rep('''        final EditText et = new EditText(this);
        et.setText(g.optString("name", ""));
        new AlertDialog.Builder(this)
                .setTitle("重命名分组")
                .setView(et)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {''',
    '''        final EditText et = new EditText(this);
        et.setText(g.optString("name", ""));
        new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_rename_group)
                .setView(et)
                .setPositiveButton(R.string.act_save, new DialogInterface.OnClickListener() {''')

rep('''                            String name = et.getText().toString().trim();
                            if (name.isEmpty()) name = "分组";''',
    '''                            String name = et.getText().toString().trim();
                            if (name.isEmpty()) name = getString(R.string.group_default);''')

rep('''                        reload();
                    }
                })
                .setNegativeButton("取消", null).show();
    }

    private void confirmDeleteGroup(final String gid) {''',
    '''                        reload();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null).show();
    }

    private void confirmDeleteGroup(final String gid) {''')

rep('''        JSONObject g = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
        final String gname = g == null ? "分组" : g.optString("name", "分组");''',
    '''        JSONObject g = WorkbenchData.findGroup(WorkbenchData.groups(cfg), gid);
        final String gname = g == null ? getString(R.string.group_default)
                : g.optString("name", getString(R.string.group_default));''')

rep('applyDelete(snapshot, "已删除分组「" + gname + "」");',
    'applyDelete(snapshot, getString(R.string.deleted_group, gname));')

rep('''        if (ids.isEmpty()) {
            toast("先选插件");
            return;
        }''',
    '''        if (ids.isEmpty()) {
            toast(getString(R.string.toast_pick_plugin));
            return;
        }''')

rep('destNames.add("根（移出分组）");',
    'destNames.add(getString(R.string.move_to_root));')

rep('''            destNames.add(g.optString("name", "分组"));
            destIds.add(g.optString("id"));
        }
        new AlertDialog.Builder(this)
                .setTitle("移动到")''',
    '''            destNames.add(g.optString("name", getString(R.string.group_default)));
            destIds.add(g.optString("id"));
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_move_to)''')

rep('applyDelete(snapshot, "已删除 " + count + " 项");',
    'applyDelete(snapshot, getString(R.string.deleted_count, count));')

rep('''        final EditText et = new EditText(this);
        et.setHint("分组名称");
        new AlertDialog.Builder(this)
                .setTitle("新建分组")
                .setView(et)
                .setPositiveButton("创建", new DialogInterface.OnClickListener() {''',
    '''        final EditText et = new EditText(this);
        et.setHint(R.string.hint_group_name);
        new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_new_group)
                .setView(et)
                .setPositiveButton(R.string.act_create, new DialogInterface.OnClickListener() {''')

rep('''                        String name = et.getText().toString().trim();
                        if (name.isEmpty()) name = "新分组";''',
    '''                        String name = et.getText().toString().trim();
                        if (name.isEmpty()) name = getString(R.string.group_new_default);''')

rep('''                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ------------------------------------------------------------ enabled''',
    '''                })
                .setNegativeButton(R.string.act_cancel, null)
                .show();
    }

    // ------------------------------------------------------------ enabled''')

rep('tv.setText(allLogs.isEmpty() ? "暂无日志" : allLogs);',
    'tv.setText(allLogs.isEmpty() ? getString(R.string.logs_empty) : allLogs);')
rep('''        new AlertDialog.Builder(this)
                .setTitle("日志")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();''',
    '''        new AlertDialog.Builder(this)
                .setTitle(R.string.logs_title)
                .setView(sv)
                .setPositiveButton(R.string.act_close, null)
                .show();''')

rep('if (in == null) { toast("读取失败"); return; }',
    'if (in == null) { toast(getString(R.string.import_read_fail)); return; }')
rep('toast("读取失败: " + t);', 'toast(getString(R.string.import_read_fail_msg, String.valueOf(t)));')
rep('toast("不是 QXW 插件"); tmp.delete(); return;', 'toast(getString(R.string.import_not_plugin)); tmp.delete(); return;')
rep('toast("插件元数据不完整"); tmp.delete(); return;', 'toast(getString(R.string.import_meta_incomplete)); tmp.delete(); return;')
rep('toast("API 版本不匹配: " + api); tmp.delete(); return;',
    'toast(getString(R.string.import_api_mismatch, String.valueOf(api))); tmp.delete(); return;')
rep('toast("已导入 " + id);', 'toast(getString(R.string.import_ok, id));')
rep('toast("导入失败: " + t);', 'toast(getString(R.string.import_fail, String.valueOf(t)));')

io.open(f, 'w', encoding='utf-8').write(s)
print('MainActivity patched')
