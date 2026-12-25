package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 历史个签详情（按 uin 读壳 files/data/signature_history_&lt;uin&gt;.json）。 */
public class SignHistoryActivity extends ThemedActivity {

    private static final String PREFS = "sign_view";

    private LinearLayout signList;
    private TextView signCount;
    private TextView signTitle;
    private TextView sortBtn;
    private TextView stopBtn;
    private String uin;
    private boolean asc;   // false = 时间倒序（新→旧）
    private final List<String> blocks = new ArrayList<String>();
    private final List<JSONObject> allItems = new ArrayList<JSONObject>();
    private final SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());

    private static final long POLL_MS = 60L;
    private static final long GRACE_MS = 3000L;

    private PtrLayout ptr;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String dataStamp = "";
    private boolean refreshing;       // 这个 QQ 正在刷新（含列表页发起的批量刷新）
    private boolean sawMine;          // 在插件 _queue 里见过自己
    private long refreshAt;
    private long stopGuardUntil;      // 刚点「停止」后忽略残余队列
    private long lastBeatAt;
    private int progressCount = -1;   // 本次抓取已拿到几条（插件 _progress）
    private int shownCount = -1;      // 屏幕上显示的条数（每 tick 最多 +1）
    private int lastRendered = -1;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            tick();
            handler.postDelayed(this, POLL_MS);
        }
    };

    private String stampOf() {
        try {
            JSONObject root = SignStore.readUin(this, uin);
            if (root == null) return "null";
            return root.optInt("count", 0) + ":" + root.optLong("updatedAt", 0L);
        } catch (Throwable t) {
            return "err";
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sign_history);

        signList = findViewById(R.id.signList);
        signCount = findViewById(R.id.signCount);
        signTitle = findViewById(R.id.signTitle);
        sortBtn = findViewById(R.id.sortBtn);
        stopBtn = findViewById(R.id.stopBtn);
        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { stopRefresh(); }
        });
        uin = getIntent().getStringExtra("uin");
        asc = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("asc", false);

        String title = (uin == null || uin.isEmpty()) ? getString(R.string.sign_title)
                : getString(R.string.sign_title_uin, uin);
        signTitle.setText(title);

        findViewById(R.id.backBtn).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        findViewById(R.id.copyAllBtn).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { copyAll(); }
        });
        sortBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                asc = !asc;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("asc", asc).apply();
                render();
            }
        });

        // 下拉刷新容器
        FrameLayout host = findViewById(R.id.signPtrHost);
        ScrollView scroll = findViewById(R.id.signScroll);
        host.removeAllViews();
        ptr = new PtrLayout(this);
        ptr.setContentView(scroll);
        host.addView(ptr, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        ptr.setOnRefreshListener(new PtrLayout.OnRefreshListener() {
            @Override public void onRefresh() { doRefresh(); }
        });

        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ptr != null) ptr.loadConfig();
        tick();   // 进来先对一次账：外面正在批量刷新时立刻亮起刷新标志
        handler.postDelayed(poll, POLL_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poll);
    }

    private String myUin() {
        if (uin != null && !uin.isEmpty()) return uin;
        String s = SignStore.selfUin(this);
        return s == null ? "" : s;
    }

    private static boolean inQueue(String q, String uin) {
        if (q == null || uin == null || uin.isEmpty()) return false;
        for (String s : q.split(",")) {
            if (s.trim().equals(uin)) return true;
        }
        return false;
    }

    /**
     * 刷新状态 / 条数都听插件的：
     *   _queue    —— 这个 QQ 还在队列里 → 刷新中（列表页发起的批量刷新也能看到）
     *   _progress —— 当前 job 已抓到第几条 → 头部「共 N 条」跟着涨
     */
    private void tick() {
        SharedPreferences p = SharePrefs.of(this, "plugin_signature-history");
        long now = System.currentTimeMillis();
        String my = myUin();
        boolean mine = inQueue(p.getString("_queue", ""), my);
        if (now < stopGuardUntil) mine = false; // 刚点停止：忽略残余队列

        int prog = -1;
        String pr = p.getString("_progress", "");
        if (pr != null && !pr.isEmpty()) {
            String[] a = pr.split(":");
            if (a.length >= 3 && my.equals(a[0])) {
                try { prog = Integer.parseInt(a[1]); } catch (Throwable ignored) {}
            }
        }

        if (mine) {
            sawMine = true;
            refreshing = true;
            lastBeatAt = now;
            if (prog >= 0) progressCount = prog;
            if (ptr != null && !ptr.isRefreshing()) ptr.setRefreshing(true);
        } else if (refreshing) {
            if (sawMine || now - refreshAt > GRACE_MS) {
                refreshing = false;
                sawMine = false;
                progressCount = -1;
                if (ptr != null) ptr.setRefreshing(false);
                load();
            }
        }
        if (refreshing && now - lastBeatAt > 180000L) {
            refreshing = false;
            sawMine = false;
            progressCount = -1;
            if (ptr != null) ptr.setRefreshing(false);
        }

        if (!stampOf().equals(dataStamp)) load();
        updateHeaderCount();
        if (stopBtn != null) stopBtn.setVisibility(refreshing ? View.VISIBLE : View.GONE);
    }

    /** 停止刷新：通知插件清空队列 + 收起本地刷新状态。 */
    private void stopRefresh() {
        SharePrefs.of(this, "plugin_signature-history").edit()
                .putString("_act_stop", String.valueOf(System.currentTimeMillis()))
                .apply();
        stopGuardUntil = System.currentTimeMillis() + 1500L;
        refreshing = false;
        sawMine = false;
        progressCount = -1;
        if (ptr != null) ptr.setRefreshing(false);
        if (stopBtn != null) stopBtn.setVisibility(View.GONE);
        load();
    }

    /** 头部条数同样只跟真实值走，每 tick 最多 +1（匀速，每个数字都过一遍）。 */
    private void updateHeaderCount() {
        int target = (refreshing && progressCount >= 0) ? progressCount : blocks.size();
        if (shownCount < 0) shownCount = target;
        if (target < shownCount) shownCount = target;
        if (shownCount < target) shownCount++;
        if (shownCount != lastRendered) {
            lastRendered = shownCount;
            signCount.setText(getString(R.string.sign_count, shownCount));
        }
    }

    /** 下拉刷新：重抓当前 QQ 号（没指定就把自己的号抓一遍）。 */
    private void doRefresh() {
        String target = uin;
        if (target == null || target.isEmpty()) target = SignStore.selfUin(this);
        if (target == null || target.isEmpty()) {
            ptr.setRefreshing(false);
            return;
        }
        if (!RuntimeInfo.read(this).isActive()) {
            Snack.show(this, getString(R.string.accounts_inactive_tip), null, null);
            ptr.setRefreshing(false);
            return;
        }
        refreshing = true;
        sawMine = false;
        refreshAt = System.currentTimeMillis();
        lastBeatAt = refreshAt;
        progressCount = -1;
        SharedPreferences p = SharePrefs.of(this, "plugin_signature-history");
        p.edit()
                .putString("_act_target_uin", target)
                .putString("_act_fetch_uin", String.valueOf(refreshAt))
                .apply();
    }

    /** 点赞行：· xxx, xxx等3人觉得很赞（与复制格式一致） */
    private String likesText(JSONObject o) {
        JSONArray likes = o.optJSONArray("likes");
        long total = o.optLong("totalLikeNum", 0L);
        if (likes != null && likes.length() > total) total = likes.length();
        if (total <= 0 && (likes == null || likes.length() == 0)) return "";
        StringBuilder sb = new StringBuilder();
        if (likes != null && likes.length() > 0) {
            for (int i = 0; i < likes.length(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(likes.optString(i));
            }
            if (total > 1) sb.append(getString(R.string.sign_likes_more, total));
            else sb.append(getString(R.string.sign_likes_one));
        } else {
            sb.append(getString(R.string.sign_likes_all, total));
        }
        return sb.toString();
    }

    /** 评论行：昵称: 内容，一行一条 */
    private String commentsText(JSONObject o) {
        JSONArray comments = o.optJSONArray("comments");
        if (comments == null || comments.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < comments.length(); i++) {
            JSONObject c = comments.optJSONObject(i);
            if (c == null) continue;
            if (sb.length() > 0) sb.append("\n");
            sb.append(c.optString("user", "")).append(": ").append(c.optString("text", ""));
        }
        return sb.toString();
    }

    /** 单条复制格式：
     *  【yyyy-MM-dd HH:mm】内容
     *  · xxx, xxx, xxx等3人觉得很赞
     *  xxx: 内容
     */
    private String block(JSONObject o) {
        StringBuilder sb = new StringBuilder();
        long t = o.optLong("time", 0L);
        sb.append("【").append(t > 0 ? fmt.format(new Date(t * 1000L)) : "").append("】")
                .append(o.optString("text", ""));
        String likes = likesText(o);
        if (!likes.isEmpty()) sb.append("\n· ").append(likes);
        String comments = commentsText(o);
        if (!comments.isEmpty()) sb.append("\n").append(comments);
        return sb.toString();
    }

    private void load() {
        allItems.clear();
        dataStamp = stampOf();
        JSONObject root = SignStore.readUin(this, uin);
        if (root == null) {
            render();
            return;
        }
        JSONArray arr = root.optJSONArray("items");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (o.optString("text", "").isEmpty()) continue;
                allItems.add(o);
            }
        }
        render();
    }

    /** 按 time 排序渲染：数据文件里的顺序不可信（新抓到的条目会被 append 到尾部）。 */
    private void render() {
        signList.removeAllViews();
        blocks.clear();
        sortBtn.setText(asc ? R.string.sign_sort_asc : R.string.sign_sort_desc);
        try {
            Collections.sort(allItems, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    long ta = a.optLong("time", 0L);
                    long tb = b.optLong("time", 0L);
                    int r = (ta == tb) ? 0 : (ta > tb ? -1 : 1);
                    if (asc) r = -r;
                    if (r != 0) return r;
                    return a.optString("feedsId", "").compareTo(b.optString("feedsId", ""));
                }
            });

            LayoutInflater inf = LayoutInflater.from(this);
            for (int i = 0; i < allItems.size(); i++) {
                JSONObject o = allItems.get(i);
                final String text = o.optString("text", "");
                final String b = block(o);
                blocks.add(b);

                View row = inf.inflate(R.layout.item_sign, signList, false);
                TextView tvText = row.findViewById(R.id.signText);
                TextView tvLikes = row.findViewById(R.id.signLikes);
                TextView tvComments = row.findViewById(R.id.signComments);
                TextView tvTime = row.findViewById(R.id.signTime);

                tvText.setText(text);
                String likes = likesText(o);
                if (!likes.isEmpty()) {
                    tvLikes.setVisibility(View.VISIBLE);
                    tvLikes.setText("· " + likes);
                }
                String comments = commentsText(o);
                if (!comments.isEmpty()) {
                    tvComments.setVisibility(View.VISIBLE);
                    tvComments.setText(comments);
                }

                long t = o.optLong("time", 0L);
                String meta = t > 0 ? fmt.format(new Date(t * 1000L)) : "";
                JSONArray cl = o.optJSONArray("comments");
                if (cl != null && cl.length() > 0) meta += getString(R.string.sign_comment_count, cl.length());
                tvTime.setText(meta);

                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { copy(b); }
                });
                ThemeTint.apply(row, ThemeManager.palette(this));
                signList.addView(row);
            }
            shownCount = blocks.size();
            lastRendered = shownCount;
            signCount.setText(getString(R.string.sign_count, blocks.size()));
        } catch (Throwable t) {
            shownCount = 0;
            lastRendered = 0;
            signCount.setText(getString(R.string.sign_count, 0));
        }
    }

    private void copyAll() {
        if (blocks.isEmpty()) {
            Toast.makeText(this, R.string.sign_no_data, Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < blocks.size(); i++) {
            if (i > 0) sb.append("\n\n");
            sb.append(blocks.get(i));
        }
        copy(sb.toString());
    }

    private void copy(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("signature", text));
            Toast.makeText(this, R.string.sign_copied, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}