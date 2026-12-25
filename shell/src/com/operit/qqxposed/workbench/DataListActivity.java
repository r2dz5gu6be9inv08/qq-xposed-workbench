package com.operit.qqxposed.workbench;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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
 * 通用数据列表页（API v2）：优先读 /sdcard/qqxw/data/&lt;key&gt;.json（兼容回退 files/data/&lt;key&gt;.json），供任意插件使用。
 * 插件侧只需 {@code ctx.putData(key, json)} + 面板 schema 里写 {@code {"type":"data","key":key}}。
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

    private final List<JSONObject> items = new ArrayList<JSONObject>();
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
        bar.setPadding(0, dp(8), 0, dp(8));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(28);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(8), 0, dp(8), 0);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bar.addView(back);

        TextView title = new TextView(this);
        title.setText(label == null ? "" : label);
        title.setTextSize(18);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        countView = new TextView(this);
        countView.setText("");
        countView.setTextSize(12);
        countView.setPadding(dp(8), 0, dp(8), 0);
        bar.addView(countView);

        TextView refreshBtn = new TextView(this);
        refreshBtn.setText(R.string.act_refresh);
        refreshBtn.setTextSize(14);
        refreshBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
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
        copyAll.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { copyAll(); }
        });
        bar.addView(copyAll);
        root.addView(bar);

        ScrollView sc = new ScrollView(this);
        listView = new LinearLayout(this);
        listView.setOrientation(LinearLayout.VERTICAL);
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

        setContentView(root);
        load();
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
        render();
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
            if (o != null) items.add(o);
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

    private void render() {
        countView.setText(getString(R.string.panel_count, items.size()));
        emptyView.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        listView.removeAllViews();

        if (!TextUtils.isEmpty(timeField)) {
            Collections.sort(items, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    long ta = timeOf(a), tb = timeOf(b);
                    return ta == tb ? 0 : (ta > tb ? -1 : 1);
                }
            });
        }

        ThemeManager.Palette pal = ThemeManager.palette(this);
        int txtColor = getResources().getColor(R.color.txt);
        int subColor = getResources().getColor(R.color.sub);

        for (int i = 0; i < items.size(); i++) {
            final JSONObject o = items.get(i);
            final String block = blockOf(o);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setBackgroundResource(R.drawable.bg_card);

            TextView t = new TextView(this);
            t.setText(titleOf(o));
            t.setTextSize(15);
            t.setTextColor(txtColor);
            row.addView(t);

            String sub = subOf(o);
            long ft = timeOf(o);
            StringBuilder meta = new StringBuilder();
            if (!sub.isEmpty()) meta.append(sub);
            if (ft > 0) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(fmt.format(new Date(ft)));
            }
            if (meta.length() > 0) {
                TextView m = new TextView(this);
                m.setText(meta.toString());
                m.setTextSize(12);
                m.setTextColor(subColor);
                row.addView(m);
            }

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { copy(block); }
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
        return ft > 0 ? "【" + fmt.format(new Date(ft)) + "】" + t : t;
    }

    private void copyAll() {
        if (items.isEmpty()) {
            Toast.makeText(this, R.string.sign_no_data, Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append("\n\n");
            sb.append(blockOf(items.get(i)));
        }
        copy(sb.toString());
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
