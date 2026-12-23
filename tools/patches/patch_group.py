# -*- coding: utf-8 -*-
import io, sys
f = 'shell/src/com/operit/qqxposed/workbench/GroupActivity.java'
s = io.open(f, encoding='utf-8').read()

def rep(a, b):
    global s
    if a not in s:
        print('NOT FOUND: ' + a[:80].replace('\n', '\\n'))
        sys.exit(1)
    s = s.replace(a, b)

rep('groupTitle.setText(group.optString("name", "分组"));',
    'groupTitle.setText(group.optString("name", getString(R.string.group_default)));')

rep('''        LayoutInflater inf = LayoutInflater.from(this);
        final View row = inf.inflate(R.layout.item_plugin, groupList, false);
        row.setTag("p:" + id);''',
    '''        LayoutInflater inf = LayoutInflater.from(this);
        final View row = inf.inflate(R.layout.item_plugin, groupList, false);
        row.setTag("p:" + id);
        ThemeManager.Palette pal = ThemeManager.palette(this);
        row.setBackground(ThemeTint.rowBackground(this, pal));''')

rep('''        TextView handle = row.findViewById(R.id.pluginHandle);
        TextView icon = row.findViewById(R.id.pluginIcon);''',
    '''        TextView handle = row.findViewById(R.id.pluginHandle);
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

rep('''        groupList.attachHandle(handle, row);''',
    '''        ThemeTint.apply(row, pal);
        if (btn.getVisibility() == View.VISIBLE) ThemeTint.primaryButton(btn, pal);
        groupList.attachHandle(handle, row);''')

rep('''                        ActionSheet.Item.of("重命名", new Runnable() {
                            @Override public void run() { renamePlugin(id, label); }
                        }),
                        ActionSheet.Item.of("移出分组", new Runnable() {
                            @Override public void run() { removeFromGroup(id); }
                        }),
                        ActionSheet.Item.danger("删除", new Runnable() {''',
    '''                        ActionSheet.Item.of(getString(R.string.act_rename), new Runnable() {
                            @Override public void run() { renamePlugin(id, label); }
                        }),
                        ActionSheet.Item.of(getString(R.string.act_remove_group), new Runnable() {
                            @Override public void run() { removeFromGroup(id); }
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
                        JSONObject c = WorkbenchData.cfg(GroupActivity.this);
                        WorkbenchData.setCustomName(c, id, et.getText().toString());
                        WorkbenchData.save(GroupActivity.this, c);
                        reload();
                    }
                })
                .setNegativeButton("取消", null).show();''',
    '''        AlertDialog dlg = new AlertDialog.Builder(this)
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
        ThemeTint.tintDialog(dlg, this);''')

rep('Snack.show(this, "已删除 " + count + " 个插件", "撤销", new Runnable() {',
    'Snack.show(this, getString(R.string.deleted_plugins_count, count), getString(R.string.act_undo), new Runnable() {')

rep('if (candidates.isEmpty()) { toast("没有可添加的插件"); return; }',
    'if (candidates.isEmpty()) { toast(getString(R.string.toast_no_plugin_to_add)); return; }')
rep('.setTitle("添加插件")', '.setTitle(R.string.dlg_add_plugin)')

rep('''        new AlertDialog.Builder(this)
                .setTitle("重命名")
                .setView(et)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String name = et.getText().toString().trim();
                        if (name.isEmpty()) name = "分组";''',
    '''        new AlertDialog.Builder(this)
                .setTitle(R.string.dlg_rename)
                .setView(et)
                .setPositiveButton(R.string.act_save, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String name = et.getText().toString().trim();
                        if (name.isEmpty()) name = getString(R.string.group_default);''')
rep('''                        reload();
                    }
                })
                .setNegativeButton("取消", null).show();
    }

    private void deleteGroup() {''',
    '''                        reload();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null).show();
    }

    private void deleteGroup() {''')

rep('''                .setTitle("删除分组")
                .setMessage("删除分组「" + group.optString("name", "") + "」？组内插件会回到主列表")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {''',
    '''                .setTitle(R.string.dlg_delete_group)
                .setMessage(getString(R.string.msg_delete_group, group.optString("name", "")))
                .setPositiveButton(R.string.act_delete, new DialogInterface.OnClickListener() {''')
rep('''                        finish();
                    }
                })
                .setNegativeButton("取消", null).show();''',
    '''                        finish();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null).show();''')

io.open(f, 'w', encoding='utf-8').write(s)
print('GroupActivity patched')