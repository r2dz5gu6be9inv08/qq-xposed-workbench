package com.operit.qqxposed.workbench;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** QQ空间 · 访客全屏页（从详情页「访客 N」点进来）：头像 + 昵称 + 时间。 */
public class QzoneVisitorsActivity extends ThemedActivity {

    private String uin;
    private LinearLayout list;
    private TextView title;
    private TextView summary;
    private final SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_qzone_visitors);

        list = findViewById(R.id.visList);
        title = findViewById(R.id.visTitle);
        summary = findViewById(R.id.visSummary);
        findViewById(R.id.visBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });

        Intent in = getIntent();
        uin = in == null ? null : in.getStringExtra("uin");
        if (uin == null || uin.isEmpty()) uin = SignStore.selfUinOf(this, "qzone_mood");

        render();
    }

    private void render() {
        JSONObject root = uin == null || uin.isEmpty()
                ? null : SignStore.readJson(this, "qzone_visitor_" + uin);
        JSONArray items = root == null ? null : root.optJSONArray("items");
        int total = root == null ? 0 : root.optInt("totalnum", 0);

        // 抓取时分页拿到过重复的人 → 按 uin+time 去重
        List<JSONObject> rows = new ArrayList<JSONObject>();
        Set<String> seen = new HashSet<String>();
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null) continue;
                String key = o.optLong("uin", 0L) + "|" + o.optLong("time", 0L);
                if (!seen.add(key)) continue;
                rows.add(o);
            }
        }
        Collections.sort(rows, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                long ta = a.optLong("time", 0L);
                long tb = b.optLong("time", 0L);
                if (ta == tb) return 0;
                return ta > tb ? -1 : 1;
            }
        });

        title.setText(getString(R.string.qzone_visitors, total > 0 ? total : rows.size()));
        if (total > rows.size()) summary.setText(getString(R.string.qzone_visitor_summary, rows.size(), total));
        else summary.setText(getString(R.string.qzone_visitor_summary_only, rows.size()));

        list.removeAllViews();
        if (rows.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(R.string.qzone_no_visitor);
            tv.setTextSize(13f);
            tv.setTextColor(getResources().getColor(R.color.sub));
            tv.setGravity(android.view.Gravity.CENTER);
            tv.setPadding(0, dp(24), 0, dp(24));
            list.addView(tv);
            return;
        }
        for (int i = 0; i < rows.size(); i++) {
            JSONObject o = rows.get(i);
            long vu = o.optLong("uin", 0L);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.bg_card);
            row.setPadding(dp(14), dp(10), dp(14), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            row.setLayoutParams(lp);

            if (vu > 0) {
                ImageView av = new ImageView(this);
                av.setBackgroundResource(R.drawable.bg_avatar_plugin);
                av.setClipToOutline(true);
                av.setScaleType(ImageView.ScaleType.CENTER_CROP);
                av.setContentDescription(getString(R.string.qzone_avatar_cd));
                av.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
                ImgLoader.load(av, "https://q1.qlogo.cn/g?b=qq&nk=" + vu + "&s=100");
                row.addView(av);
            }

            String nick = o.optString("nick", "");
            if (nick.isEmpty()) nick = vu > 0 ? String.valueOf(vu) : o.optString("text", "");

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = dp(12);
            col.setLayoutParams(clp);

            TextView tvNick = new TextView(this);
            tvNick.setText(nick);
            tvNick.setTextSize(15f);
            tvNick.setTextColor(getResources().getColor(R.color.txt));
            tvNick.setSingleLine(true);
            tvNick.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tvNick.setTextIsSelectable(true);
            col.addView(tvNick);

            long t = o.optLong("time", 0L);
            TextView tvTime = new TextView(this);
            tvTime.setText(t > 0 ? fmt.format(new Date(t * 1000L)) : "");
            tvTime.setTextSize(12f);
            tvTime.setTextColor(getResources().getColor(R.color.sub));
            tvTime.setPadding(0, dp(2), 0, 0);
            col.addView(tvTime);
            row.addView(col);

            list.addView(row);
        }
    }
}