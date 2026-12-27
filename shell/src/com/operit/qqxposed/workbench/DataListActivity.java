package com.operit.qqxposed.workbench;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 通用数据列表页（API v4）：优先读 /sdcard/qqxw/data/&lt;key&gt;.json（兼容回退 files/data/&lt;key&gt;.json），供任意插件使用。
 * 新增实时搜索过滤、排序切换、过滤计数、长按操作菜单（复制内容 / 复制原始 JSON）、下拉刷新。
 * 支持 JSON 形状：数组 / {"items":[...]} / {"list":[...]} / {"data":[...]}。
 * Intent extras：key、label、titleField、timeField、subField、copyField。
 */
public class DataListActivity extends ThemedActivity {

    private static final String[] AUTO_TITLE = {"text", "title", "name", "content", "msg", "value", "id"};

    private String key;
    private String titleField;
    private String timeField;
    private String subField;
    private String copyField;

    private LinearLayout listView;
    private TextView emptyView;
    private TextView countView;
    private TextView sortBtn;
    private EditText searchInput;
    private TextView clearSearchBtn;

    private String query = "";
    private boolean sortDesc = true;

    private final List<JSONObject> items = new ArrayList<JSONObject>();
    private final List<JSONObject> visible = new ArrayList<JSONObject>();
    private final SimpleDateFormat fmt =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent it = getIntent();
        key = it.getStringExtra("key");
        titleField = it.getStringExtra("titleField");
        timeField = it.getStringExtra("timeField");
        subField = it.getStringExtra("subField");
        copyField = it.getStringExtra("copyField");
        String label = it.getStringExtra("label");
        if (TextUtils.isEmpty(label)) label = key;

        ThemeManager.Palette pal = ThemeManager.palette(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, dp(12), pad, 0);

        // 顶栏：返回 + 标题 + 条数 + 刷新 + 复制全部
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(8), 0, dp(6));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(28);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(8), 0, dp(8), 0);
        back.setBackground(ThemeTint.touchBg(pal));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bar.addView(back);

        TextView title = new TextView(this);
        title.setText(label == null ? "" : label);
        title.setTextSize(18);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        countView = new TextView(this);
        countView.setText("");
        countView.setTextSize(12);
        countView.setPadding(dp(6), 0, dp(6), 0);
        bar.addView(countView);

        TextView refreshBtn = new TextView(this);
        refreshBtn.setText(R.string.act_refresh);
        refreshBtn.setTextSize(14);
        refreshBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        refreshBtn.setBackground(ThemeTint.touchBg(pal));
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                load();
                Toast.makeText(DataListActivity.this, R.string.toast_refreshed, Toast.LENGTH_SHORT).show();
            }
        });
        bar.addView(refreshBtn);

        TextView copyAll = new TextView(this);
        copyAll.setText(R.string.act_copy);
        copyAll.setTextSize(14);
        copyAll.setPadding(dp(8), dp(4), dp(8), dp(4));
        copyAll.setBackground(ThemeTint.touchBg(pal));
        copyAll.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { copyAll(); }
        });
        bar.addView(copyAll);
        root.addView(bar);

        // 搜索过滤栏 + 排序切换 chip
        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        toolRow.setPadding(0, dp(4), 0, dp(8));

        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(ThemeTint.fieldBackground(this, pal));
        searchBox.setPadding(dp(12), dp(2), dp(6), dp(2));

        searchInput = new EditText(this);
        searchInput.setHint(R.string.list_search_hint);
        searchInput.setSingleLine(true);
        searchInput.setTextSize(14);
        searchInput.setBackground(null);
        searchInput.setTextColor(getResources().getColor(R.color.txt));
        searchInput.setHintTextColor(getResources().getColor(R.color.sub));
        searchInput.setPadding(0, dp(6), 0, dp(6));
        searchBox.addView(searchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        clearSearchBtn = new TextView(this);
        clearSearchBtn.setText("×");
        clearSearchBtn.setTextSize(18);
        clearSearchBtn.setTextColor(getResources().getColor(R.color.sub));
        clearSearchBtn.setGravity(Gravity.CENTER);
        clearSearchBtn.setPadding(dp(8), dp(2), dp(8), dp(2));
        clearSearchBtn.setVisibility(View.GONE);
        clearSearchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { searchInput.setText(""); }
        });
        searchBox.addView(clearSearchBtn);

        toolRow.addView(searchBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sortBtn = new TextView(this);
        sortBtn.setTextSize(12);
        sortBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        sortBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        sortBtn.setGravity(Gravity.CENTER);
        updateSortLabel(pal);
        sortBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sortDesc = !sortDesc;
                updateSortLabel(ThemeManager.palette(DataListActivity.this));
                applyFilterAndRender();
            }
        });
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sortLp.leftMargin = dp(8);
        toolRow.addView(sortBtn, sortLp);
        root.addView(toolRow);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String next = s == null ? "" : s.toString().trim();
                clearSearchBtn.setVisibility(next.isEmpty() ? View.GONE : View.VISIBLE);
                if (!next.equals(query)) {
                    query = next;
                    applyFilterAndRender();
                }
            }
        });

        ScrollView sc = new ScrollView(this);
        listView = new LinearLayout(this);
        listView.setOrientation(LinearLayout.VERTICAL);
        listView.setPadding(0, 0, 0, dp(24));
        sc.addView(listView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(sc, slp);

        emptyView = new TextView(this);
        emptyView.setText(R.string.sign_no_data);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(0, dp(48), 0, 0);
        root.addView(emptyView);

        ThemeTint.apply(root, pal);
        title.setTextColor(getResources().getColor(R.color.txt));
        countView.setTextColor(pal.primary);
        refreshBtn.setTextColor(pal.primary);
        copyAll.setTextColor(pal.primary);
        emptyView.setTextColor(getResources().getColor(R.color.sub));
        updateSortLabel(pal);

        setContentView(root);
        load();
    }

    private void updateSortLabel(ThemeManager.Palette pal) {
        if (sortBtn == null) return;
        boolean hasTime = !TextUtils.isEmpty(timeField);
        if (hasTime) {
            sortBtn.setText(sortDesc ? R.string.list_sort_time_desc : R.string.list_sort_time_asc);
        } else {
            sortBtn.setText(sortDesc ? R.string.list_sort_seq_desc : R.string.list_sort_seq_asc);
        }
        sortBtn.setBackground(ThemeTint.chip(this, pal, false));
        sortBtn.setTextColor(pal.onSecondaryContainer);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (listView != null) load();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void load() {
        items.clear();
        try {
            String safe = key == null ? "_" : key.replaceAll("[^a-zA-Z0-9_-]", "_");
            // 与 HostChannel.putData 对齐：优先读 /sdcard/qqxw/data/<safe>.json，兼容旧版 files/data/<safe>.json
            File f = HostChannel.file("data", safe + ".json");
            if (!f.exists()) {
                f = new File(new File(getFilesDir(), "data"), safe + ".json");
            }
            if (f.exists()) {
                String js = new String(PluginStore.readAll(f), StandardCharsets.UTF_8);
                parse(js);
            }
        } catch (Throwable ignored) {
        }
        applyFilterAndRender();
    }

    private void parse(String js) {
        try {
            String trim = js.trim();
            if (trim.startsWith("[")) {
                addArray(new JSONArray(trim));
                return;
            }
            JSONObject o = new JSONObject(trim);
            JSONArray arr = o.optJSONArray("items");
            if (arr == null) arr = o.optJSONArray("list");
            if (arr == null) arr = o.optJSONArray("data");
            if (arr != null) addArray(arr);
        } catch (Throwable ignored) {
        }
    }

    private void addArray(JSONArray arr) {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) { PanelI18n.decodeEmojiIn(this, o); items.add(o); }
        }
    }

    private String titleOf(JSONObject o) {
        if (!TextUtils.isEmpty(titleField)) {
            String v = o.optString(titleField, "");
            if (!v.isEmpty()) return v;
        }
        for (String k : AUTO_TITLE) {
            String v = o.optString(k, "");
            if (!v.isEmpty()) return v;
        }
        return o.toString();
    }

    private long timeOf(JSONObject o) {
        if (TextUtils.isEmpty(timeField)) return 0L;
        long t = o.optLong(timeField, 0L);
        if (t > 0 && t < 100000000000L) t *= 1000L;   // 秒 → 毫秒
        return t;
    }

    private String subOf(JSONObject o) {
        if (TextUtils.isEmpty(subField)) return "";
        return o.optString(subField, "");
    }

    private void applyFilterAndRender() {
        visible.clear();
        String qLower = query.toLowerCase(Locale.ROOT);
        for (int i = 0; i < items.size(); i++) {
            JSONObject o = items.get(i);
            if (qLower.isEmpty()) {
                visible.add(o);
                continue;
            }
            String t = titleOf(o).toLowerCase(Locale.ROOT);
            String s = subOf(o).toLowerCase(Locale.ROOT);
            long ft = timeOf(o);
            String timeStr = ft > 0 ? fmt.format(new Date(ft)).toLowerCase(Locale.ROOT) : "";
            if (t.contains(qLower) || s.contains(qLower) || timeStr.contains(qLower)) {
                visible.add(o);
            }
        }

        if (!TextUtils.isEmpty(timeField)) {
            Collections.sort(visible, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    long ta = timeOf(a), tb = timeOf(b);
                    if (ta == tb) return 0;
                    return sortDesc ? (ta > tb ? -1 : 1) : (ta > tb ? 1 : -1);
                }
            });
        } else if (!sortDesc) {
            Collections.reverse(visible);
        }

        render();
    }

    private void render() {
        if (query.isEmpty()) {
            countView.setText(getString(R.string.panel_count, items.size()));
        } else {
            countView.setText(visible.size() + " / " + items.size());
        }
        if (visible.isEmpty()) {
            emptyView.setText(items.isEmpty() ? getString(R.string.sign_no_data) : getString(R.string.list_no_match));
            emptyView.setVisibility(View.VISIBLE);
        } else {
            emptyView.setVisibility(View.GONE);
        }
        listView.removeAllViews();

        ThemeManager.Palette pal = ThemeManager.palette(this);
        int txtColor = getResources().getColor(R.color.txt);
        int subColor = getResources().getColor(R.color.sub);

        for (int i = 0; i < visible.size(); i++) {
            final JSONObject o = visible.get(i);
            final String block = blockOf(o);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(14), dp(10), dp(14), dp(10));
            row.setBackgroundResource(R.drawable.bg_card);

            TextView t = new TextView(this);
            t.setText(titleOf(o));
            t.setTextSize(15);
            t.setTextColor(txtColor);
            t.setLineSpacing(dp(2), 1f);
            row.addView(t);

            String sub = subOf(o);
            long ft = timeOf(o);
            StringBuilder meta = new StringBuilder();
            meta.append("#").append(i + 1);
            if (!sub.isEmpty()) meta.append(" · ").append(sub);
            if (ft > 0) {
                meta.append(" · ").append(fmt.format(new Date(ft)));
            }
            TextView m = new TextView(this);
            m.setText(meta.toString());
            m.setTextSize(12);
            m.setTextColor(subColor);
            m.setPadding(0, dp(4), 0, 0);
            row.addView(m);

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { copy(block); }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    ActionSheet.show(DataListActivity.this, null,
                            ActionSheet.Item.of(getString(R.string.list_copy_text), new Runnable() {
                                @Override public void run() { copy(block); }
                            }),
                            ActionSheet.Item.of(getString(R.string.list_copy_json), new Runnable() {
                                @Override public void run() { copy(o.toString()); }
                            }));
                    return true;
                }
            });
            ThemeTint.apply(row, pal);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(8);
            listView.addView(row, lp);
        }
    }

    private String blockOf(JSONObject o) {
        if (!TextUtils.isEmpty(copyField)) {
            String v = o.optString(copyField, "");
            if (!v.isEmpty()) return v;
        }
        String t = titleOf(o);
        long ft = timeOf(o);
        if (ft > 0) {
            // 匿问我答数据：时间独占一行，下面才是「问：…/答：…」
            boolean qa = key != null && key.startsWith("anonymous_qa");
            return "【" + fmt.format(new Date(ft)) + "】" + (qa ? "\n" : "") + t;
        }
        return t;
    }

    private void copyAll() {
        List<JSONObject> src = visible;
        if (src.isEmpty()) {
            Toast.makeText(this, R.string.sign_no_data, Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < src.size(); i++) {
            if (i > 0) sb.append("\n\n");
            sb.append(blockOf(src.get(i)));
        }
        copy(sb.toString());
        if (!query.isEmpty()) {
            Toast.makeText(this, getString(R.string.list_copied_filtered, src.size()), Toast.LENGTH_SHORT).show();
        }
    }

    private void copy(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("data", text));
            Toast.makeText(this, R.string.sign_copied, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}
