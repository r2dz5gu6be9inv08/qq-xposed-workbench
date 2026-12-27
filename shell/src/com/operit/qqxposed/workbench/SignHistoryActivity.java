package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.app.AlertDialog;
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
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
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

    /** 页面参数：默认历史个签；qzone 走 QQ空间的数据前缀和文案。 */
    private String dataPrefix = SignStore.LEGACY;
    private String pluginId = "signature-history";
    /** QQ空间模式：一页里同时渲染 说说 + 照片网格 + 访客（不分 tab）。 */
    private boolean isQzone;
    /** 匿问我答模式：同一套详情页渲染，只换标题与文案。 */
    private boolean isAnon;
    private JSONArray photos;
    private JSONArray visitors;
    private JSONArray messages;
    private int visitorTotal;          // 访客总数（totalnum，列表只有前几页）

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

    private static final long POLL_MS_ACTIVE = 250L;
    private static final long POLL_MS_IDLE = 1500L;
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
            handler.postDelayed(this, refreshing ? POLL_MS_ACTIVE : POLL_MS_IDLE);
        }
    };

    private String stampOf() {
        try {
            JSONObject root = SignStore.readUinOf(this, dataPrefix, uin);
            if (root == null) return "null";
            String s = root.optInt("count", 0) + ":" + root.optLong("updatedAt", 0L);
            if (isQzone) {
                JSONObject p = SignStore.readJson(this, "qzone_albumphoto_" + myUin());
                JSONObject v = SignStore.readJson(this, "qzone_visitor_" + myUin());
                JSONObject m = SignStore.readJson(this, "qzone_message_" + myUin());
                s += "|" + (p == null ? 0 : p.optLong("updatedAt", 0L))
                        + "|" + (v == null ? 0 : v.optLong("updatedAt", 0L))
                        + "|" + (m == null ? 0 : m.optLong("updatedAt", 0L));
            }
            return s;
        } catch (Throwable t) {
            return "err";
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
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
        String dp = getIntent().getStringExtra("dataPrefix");
        if (dp != null && !dp.isEmpty()) dataPrefix = dp;
        String pid = getIntent().getStringExtra("pluginId");
        if (pid != null && !pid.isEmpty()) pluginId = pid;
        isQzone = "qzone-dump".equals(pluginId);
        isAnon = "anonymous-qa".equals(pluginId);
        asc = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("asc", false);

        String customTitle = getIntent().getStringExtra("titleText");
        String title;
        if (customTitle != null && !customTitle.isEmpty()) {
            title = (uin == null || uin.isEmpty()) ? customTitle : (customTitle + " · " + uin);
        } else {
            int titleRes = isQzone ? R.string.qzone_title : (isAnon ? R.string.anon_title : R.string.sign_title);
            int titleUinRes = isQzone ? R.string.qzone_title_uin : (isAnon ? R.string.anon_title_uin : R.string.sign_title_uin);
            title = (uin == null || uin.isEmpty())
                    ? getString(titleRes)
                    : getString(titleUinRes, uin);
        }
        signTitle.setText(title);

        findViewById(R.id.backBtn).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        // 历史个签用 ic_copy_24（另一个 AI 改的 ImageView）；QQ空间换成自绘的导出图标
        ImageView copyAllBtn = findViewById(R.id.copyAllBtn);
        if (isQzone) {
            copyAllBtn.setImageResource(R.drawable.ic_export_24);
            copyAllBtn.setContentDescription(getString(R.string.cd_export));
        }
        copyAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (isQzone) exportQzone(); else copyAll();
            }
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
        handler.postDelayed(poll, refreshing ? POLL_MS_ACTIVE : POLL_MS_IDLE);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poll);
    }

    private String myUin() {
        if (uin != null && !uin.isEmpty()) return uin;
        String s = SignStore.selfUinOf(this, dataPrefix);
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
        SharedPreferences p = SharePrefs.of(this, "plugin_" + pluginId);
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
        SharePrefs.of(this, "plugin_" + pluginId).edit()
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
        if (isQzone) {
            // QQ空间：条数已在区块标题 + 跳转条里，顶部这行平时收起，只在刷新时当进度显示
            int vis = refreshing ? View.VISIBLE : View.GONE;
            if (signCount.getVisibility() != vis) signCount.setVisibility(vis);
        }
    }

    /** 下拉刷新：重抓当前 QQ 号（没指定就把自己的号抓一遍）。 */
    private void doRefresh() {
        String target = uin;
        if (target == null || target.isEmpty()) target = SignStore.selfUinOf(this, dataPrefix);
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
        SharedPreferences p = SharePrefs.of(this, "plugin_" + pluginId);
        p.edit()
                .putString("_act_target_uin", target)
                .putString("_act_fetch_uin", String.valueOf(refreshAt))
                .apply();
        if (isQzone) {
            // 头部个签来自 signature-history 的数据 → 顺手让它也刷一次这个 QQ
            SharePrefs.of(this, "plugin_signature-history").edit()
                    .putString("_act_target_uin", target)
                    .putString("_act_fetch_uin", String.valueOf(refreshAt))
                    .apply();
        }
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
        sb.append("【").append(t > 0 ? fmt.format(new Date(t * 1000L)) : "").append("】");
        // 匿问我答：时间独占一行，下面才是「问：…/答：…」
        if (isAnon) sb.append("\n");
        sb.append(o.optString("text", ""));
        String likes = likesText(o);
        if (!likes.isEmpty()) sb.append("\n· ").append(likes);
        String comments = commentsText(o);
        if (!comments.isEmpty()) sb.append("\n").append(comments);
        return sb.toString();
    }

    private void load() {
        allItems.clear();
        photos = null;
        visitors = null;
        messages = null;
        visitorTotal = 0;
        dataStamp = stampOf();
        if (isQzone) {
            String u = myUin();
            JSONObject pj = SignStore.readJson(this, "qzone_albumphoto_" + u);
            if (pj != null) { PanelI18n.decodeEmojiIn(this, pj); photos = pj.optJSONArray("items"); }
            JSONObject vj = SignStore.readJson(this, "qzone_visitor_" + u);
            if (vj != null) {
                PanelI18n.decodeEmojiIn(this, vj);
                visitors = vj.optJSONArray("items");
                visitorTotal = vj.optInt("totalnum", 0);
            }
            JSONObject mj = SignStore.readJson(this, "qzone_message_" + u);
            if (mj != null) { PanelI18n.decodeEmojiIn(this, mj); messages = mj.optJSONArray("items"); }
        }
        JSONObject root = SignStore.readUinOf(this, dataPrefix, uin);
        if (root == null) {
            render();
            return;
        }
        PanelI18n.decodeEmojiIn(this, root);   // [em]e123[/em] → emoji（码表解码，全展示/复制统一生效）
        java.util.HashSet<String> seenKeys = new java.util.HashSet<String>();
        JSONArray arr = root.optJSONArray("items");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                // 纯图片说说没有正文（text 为空）→ 只要有 media 也要显示（以前无条件跳过 → 图说说丢了）
                JSONArray md = o.optJSONArray("media");
                if (o.optString("text", "").isEmpty() && (md == null || md.length() == 0)) continue;
                String fid = o.optString("feedsId", "");
                String dk = !fid.isEmpty() ? ("id:" + fid) : ("t:" + o.optLong("time", 0L) + "\0" + o.optString("text", ""));
                if (seenKeys.add(dk)) allItems.add(o);
            }
        }
        // feed 协议没返回的那几条（taotao CGI 的 msglist 补出来的）去重后一起显示
        JSONArray extra = root.optJSONArray("extraItems");
        if (extra != null) {
            for (int i = 0; i < extra.length(); i++) {
                JSONObject o = extra.optJSONObject(i);
                if (o == null) continue;
                JSONArray md = o.optJSONArray("media");
                if (o.optString("text", "").isEmpty() && (md == null || md.length() == 0)) continue;
                String fid = o.optString("feedsId", "");
                String dk = !fid.isEmpty() ? ("id:" + fid) : ("t:" + o.optLong("time", 0L) + "\0" + o.optString("text", ""));
                if (seenKeys.add(dk)) allItems.add(o);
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

            if (isQzone) addQzoneHeader();
            if (isQzone) addQzoneStats();
            if (isQzone) addMessages();
            if (isQzone) signList.addView(sectionHead(getString(R.string.qzone_all_feed)));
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
                if (text.isEmpty()) tvText.setVisibility(View.GONE);   // 纯图片说说没有正文，别留一行空
                if (isQzone) tvText.setTextIsSelectable(true);   // 长按选字复制
                if (isQzone && text.length() > 140) {
                    tvText.setMaxLines(6);
                    tvText.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    final TextView tvX = tvText;
                    final TextView more = new TextView(this);
                    more.setText(R.string.qzone_expand);
                    more.setTextColor(getResources().getColor(R.color.primary));
                    more.setTextSize(13f);
                    more.setPadding(0, dp(4), 0, 0);
                    more.setClickable(true);
                    more.setOnClickListener(new View.OnClickListener() {
                        boolean open;
                        @Override public void onClick(View v) {
                            open = !open;
                            tvX.setMaxLines(open ? 100000 : 6);
                            tvX.setEllipsize(open ? null : android.text.TextUtils.TruncateAt.END);
                            ((TextView) v).setText(open ? R.string.qzone_collapse : R.string.qzone_expand);
                        }
                    });
                    ((LinearLayout) row).addView(more, 1);
                }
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
                if (isQzone) {
                    tvLikes.setTextIsSelectable(true);
                    tvComments.setTextIsSelectable(true);
                    // QQ空间不要「点一下整条复制」，改成文字可选（长按选字）。顺手藏掉那个复制图标
                    View ci = row.findViewById(R.id.signCopyIcon);
                    if (ci != null) ci.setVisibility(View.GONE);
                }

                long t = o.optLong("time", 0L);
                String meta = t > 0 ? fmt.format(new Date(t * 1000L)) : "";
                JSONArray cl = o.optJSONArray("comments");
                if (cl != null && cl.length() > 0) meta += getString(R.string.sign_comment_count, cl.length());
                tvTime.setText(meta);
                if (isQzone) addItemMedia((LinearLayout) row, o.optJSONArray("media"));
                if (isQzone) addItemStats((LinearLayout) row, o.optJSONObject("stats"));

                if (!isQzone) {
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { copy(b); }
                    });
                }
                if (isQzone) {
                    row.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override public boolean onLongClick(View v) { showQzoneItemMenu(o); return true; }
                    });
                }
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

    /** 说说自己的图片/视频（挂在卡片底部）：横向小条，点开看图/播放。 */
    private void addItemMedia(LinearLayout card, JSONArray media) {
        if (media == null || media.length() == 0) return;
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        int size = dp(96);
        int gap = dp(6);
        for (int i = 0; i < media.length(); i++) {
            JSONObject m = media.optJSONObject(i);
            if (m == null) continue;
            final String type = m.optString("type", "photo");
            final String url = m.optString("url", "");
            final String cover = m.optString("cover", "");
            if (url.isEmpty()) continue;
            boolean video = "video".equals(type);

            FrameLayout cell = new FrameLayout(this);
            cell.setBackgroundColor(getResources().getColor(R.color.surfaceContainerHigh));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            if (i > 0) lp.leftMargin = gap;
            cell.setLayoutParams(lp);

            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            cell.addView(iv);
            if (video) {
                if (!cover.isEmpty()) ImgLoader.load(iv, cover);
                TextView play = new TextView(this);
                play.setText("▶");
                play.setTextSize(22f);
                play.setTextColor(0xFFFFFFFF);
                play.setShadowLayer(6f, 0f, 1f, 0xCC000000);
                play.setBackgroundColor(0x33000000);
                play.setGravity(android.view.Gravity.CENTER);
                play.setLayoutParams(new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                cell.addView(play);
            } else {
                ImgLoader.load(iv, url);
            }
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (video) openVideoViewer(url); else openImageViewer(url);
                }
            });
            strip.addView(cell);
        }
        if (strip.getChildCount() == 0) return;
        hs.addView(strip);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(8);
        card.addView(hs, hlp);
    }

    /** 全屏看图（App 内，不跳出去）。点一下关闭。 */
    private void openImageViewer(final String url) {
        final android.app.Dialog d = new android.app.Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        ImageView iv = new ImageView(this);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        d.setContentView(iv);
        iv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        d.show();
        ImgLoader.loadFull(iv, url);
    }

    /** 全屏播放视频（VideoView，网络直链）。 */
    private void openVideoViewer(final String url) {
        final android.app.Dialog d = new android.app.Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        android.widget.VideoView vv = new android.widget.VideoView(this);
        d.setContentView(vv);
        android.widget.MediaController mc = new android.widget.MediaController(this);
        vv.setMediaController(mc);
        vv.setVideoURI(android.net.Uri.parse(url));
        vv.setOnPreparedListener(new android.media.MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(android.media.MediaPlayer mp) {
                vv.start();
            }
        });
        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface di) {
                try { vv.stopPlayback(); } catch (Throwable ignored) {}
            }
        });
        d.show();
    }

    /** QQ空间 · 区块大标题（说说 / 留言板 / 访客）：粗体 + 计数，区块之间用留白拉开。 */
    private TextView sectionHead(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(16f);
        tv.setTextColor(getResources().getColor(R.color.txt));
        tv.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(18);
        lp.bottomMargin = dp(8);
        tv.setLayoutParams(lp);
        return tv;
    }

    /** QQ空间 · 空态提示（居中一行小字）。 */
    private void emptyHint(int strRes) {
        TextView tv = new TextView(this);
        tv.setText(strRes);
        tv.setTextSize(13f);
        tv.setTextColor(getResources().getColor(R.color.sub));
        tv.setGravity(android.view.Gravity.CENTER);
        tv.setPadding(0, dp(12), 0, dp(12));
        signList.addView(tv);
    }
/** QQ空间 · 个人档数据行：说说 / 相册 / 留言 / 访客（数字在上，标签在下，像 QQ空间个人档）。 */
    private void addQzoneStats() {
        int nPhoto = photos == null ? 0 : photos.length();
        int nMsg = messages == null ? 0 : messages.length();
        int nVis = visitorTotal > 0 ? visitorTotal : (visitors == null ? 0 : visitors.length());
        // 说说总数：feed 协议只回本页 items，QQ 上显示的「说说 N」是 taotao CGI 的 total
        int nMood = allItems.size();
        JSONObject mr = SignStore.readUinOf(this, "qzone_mood", myUin());
        if (mr != null) nMood = mr.optInt("moodTotal", nMood);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        addStatCell(row, String.valueOf(nMood), getString(R.string.qzone_stat_mood));
        addStatCell(row, String.valueOf(nPhoto), getString(R.string.qzone_stat_album));
        addStatCell(row, String.valueOf(nMsg), getString(R.string.qzone_stat_msg));
        LinearLayout visCell = addStatCell(row, String.valueOf(nVis),
                getString(R.string.qzone_stat_visitor));
        // 访客可点 → 全屏访客页（和 QQ 空间一样）
        visCell.setClickable(true);
        visCell.setFocusable(true);
        visCell.setBackgroundResource(R.drawable.bg_row_ripple);
        visCell.setContentDescription(getString(R.string.qzone_visitors, nVis));
        visCell.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                android.content.Intent it = new android.content.Intent(
                        SignHistoryActivity.this, QzoneVisitorsActivity.class);
                it.putExtra("uin", myUin());
                startActivity(it);
            }
        });
        signList.addView(row);
    }

    private LinearLayout addStatCell(LinearLayout row, String num, String label) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        cell.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvN = new TextView(this);
        tvN.setText(num);
        tvN.setTextSize(18f);
        tvN.setTextColor(getResources().getColor(R.color.txt));
        tvN.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        tvN.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        cell.addView(tvN);

        TextView tvL = new TextView(this);
        tvL.setText(label);
        tvL.setTextSize(12f);
        tvL.setTextColor(getResources().getColor(R.color.sub));
        tvL.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        tvL.setPadding(0, dp(2), 0, 0);
        cell.addView(tvL);

        row.addView(cell);
        return cell;
    }

    /** 昵称：说说 rsp 里 loginuin_info.nickname 存进了 qzone_mood_<uin>.nick。 */
    private String qzoneNick(String u) {
        try {
            JSONObject root = SignStore.readUinOf(this, "qzone_mood", u);
            return root == null ? "" : PanelI18n.decodeEmoji(this, root.optString("nick", ""));
        } catch (Throwable t) {
            return "";
        }
    }


    /** QQ空间 · 留言：横向滚动小卡片（像 QQ空间的「留言/踩」那一排）。 */
    private void addMessages() {
        if (messages == null) return;
        signList.addView(sectionHead(getString(R.string.qzone_messages) + " · " + messages.length()));
        if (messages.length() == 0) {
            emptyHint(R.string.qzone_no_message);
            return;
        }
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(strip);

        for (int i = 0; i < messages.length(); i++) {
            JSONObject o = messages.optJSONObject(i);
            if (o == null) continue;
            String nm = o.optString("name", "");
            String ct = o.optString("content", "");
            long vu = o.optLong("uin", 0);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            // 统一底色（原来 4 色轮转，一块一样看着参差不齐）
            card.setBackgroundResource(R.drawable.bg_msg_card);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            // 固定尺寸：所有留言卡片一样大（高度不再随内容长短参差）
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(150), dp(96));
            lp.rightMargin = dp(8);
            card.setLayoutParams(lp);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(android.view.Gravity.CENTER_VERTICAL);
            if (vu > 0) {
                ImageView av = new ImageView(this);
                av.setBackgroundResource(R.drawable.bg_avatar_plugin);
                av.setClipToOutline(true);
                av.setScaleType(ImageView.ScaleType.CENTER_CROP);
                av.setLayoutParams(new LinearLayout.LayoutParams(dp(22), dp(22)));
                ImgLoader.load(av, "https://q1.qlogo.cn/g?b=qq&nk=" + vu + "&s=100");
                top.addView(av);
            }
            TextView tvNick = new TextView(this);
            tvNick.setText(nm.isEmpty() ? String.valueOf(vu) : nm);
            tvNick.setTextSize(12f);
            tvNick.setTextColor(getResources().getColor(R.color.sub));
            tvNick.setSingleLine(true);
            tvNick.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = dp(6);
            tvNick.setLayoutParams(nlp);
            top.addView(tvNick);
            card.addView(top);

            TextView tvBody = new TextView(this);
            tvBody.setText(ct);
            tvBody.setTextSize(14f);
            tvBody.setTextColor(getResources().getColor(R.color.txt));
            tvBody.setMaxLines(1);
            tvBody.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tvBody.setPadding(0, dp(8), 0, 0);
            tvBody.setIncludeFontPadding(false);
            card.addView(tvBody);

            int replynum = o.optInt("replynum", 0);
            if (replynum > 0) {
                TextView tvRep = new TextView(this);
                tvRep.setText(replynum + " 条回复");
                tvRep.setTextSize(11f);
                tvRep.setTextColor(getResources().getColor(R.color.sub));
                tvRep.setPadding(0, dp(4), 0, 0);
                tvRep.setIncludeFontPadding(false);
                card.addView(tvRep);
            }

            // 点卡片 → 看这条留言的回复
            final JSONObject msgItem = o;
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showMessageReplies(msgItem); }
            });

            strip.addView(card);
        }
        signList.addView(hs);
    }

    /** QQ空间 · 留言回复弹窗：点留言卡片看这条留言下的全部回复。 */
    private void showMessageReplies(JSONObject m) {
        if (m == null) return;
        String name = m.optString("name", "");
        String content = m.optString("content", "");
        StringBuilder sb = new StringBuilder();
        JSONArray rl = m.optJSONArray("replies");
        if (rl != null) {
            for (int i = 0; i < rl.length(); i++) {
                JSONObject r = rl.optJSONObject(i);
                if (r == null) continue;
                String rn = r.optString("nick", "");
                String rc = r.optString("content", "");
                if (sb.length() > 0) sb.append("\n");
                sb.append(rn.isEmpty() ? "" : rn + "：").append(rc);
            }
        }
        if (sb.length() == 0) sb.append(content);
        String title = content.isEmpty() ? name : content;
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(sb.toString())
                .setPositiveButton(android.R.string.ok, null)
                .show();
        ThemeTint.tintDialog(dlg, this);
    }

    /** QQ空间 · 说说互动行：图标+数字（赞 / 评 / 转 / 浏览，像 QQ 空间），下面跟赞过的人 / 转发的人 / 评论。 */
    private void addItemStats(LinearLayout card, JSONObject st) {
        if (st == null || st.length() == 0) return;
        int like = st.optInt("like", 0);
        int cmt = st.optInt("comment", 0);
        int share = st.optInt("share", 0);
        int fwd = st.optInt("forward", 0);
        int view = st.optInt("view", 0);
        if (share <= 0 && fwd > 0) share = fwd;
        boolean any = like > 0 || cmt > 0 || share > 0 || view > 0;
        int col = getResources().getColor(R.color.onSurfaceVariant);
        if (any) {
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
            bar.setPadding(0, dp(8), 0, 0);
            addStatIcon(bar, R.drawable.ic_stat_like_24, like, col);
            addStatIcon(bar, R.drawable.ic_stat_comment_24, cmt, col);
            addStatIcon(bar, R.drawable.ic_stat_share_24, share, col);
            addStatIcon(bar, R.drawable.ic_stat_view_24, view, col);
            card.addView(bar);
        }
        JSONArray likers = st.optJSONArray("likers");
        if (likers != null && likers.length() > 0) {
            TextView lt = new TextView(this);
            lt.setTextSize(12f);
            lt.setTextColor(col);
            lt.setPadding(0, dp(2), 0, 0);
            lt.setText(getString(R.string.qzone_likers, joinNames(likers)));
            card.addView(lt);
        }
        JSONArray fwds = st.optJSONArray("forwarders");
        if (fwds != null && fwds.length() > 0) {
            TextView ft = new TextView(this);
            ft.setTextSize(12f);
            ft.setTextColor(col);
            ft.setPadding(0, dp(2), 0, 0);
            ft.setText(getString(R.string.qzone_forwarders, joinNames(fwds)));
            card.addView(ft);
        }
        JSONArray cs = st.optJSONArray("comments");
        if (cs != null) {
            for (int i = 0; i < cs.length(); i++) {
                JSONObject c = cs.optJSONObject(i);
                if (c == null) continue;
                String n = c.optString("name", "");
                String ct2 = c.optString("text", "");
                if (ct2.isEmpty()) continue;
                TextView ct = new TextView(this);
                ct.setTextSize(13f);
                ct.setTextColor(getResources().getColor(R.color.onSurface));
                ct.setPadding(0, dp(2), 0, 0);
                ct.setText(n.isEmpty() ? ct2 : n + "：" + ct2);
                card.addView(ct);
            }
        }
    }

    /** 互动栏里的一格：小图标 + 数字（QQ 空间的信息条是图形化的，不是一行文字）。 */
    private void addStatIcon(LinearLayout bar, int iconRes, int n, int col) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(14);
        box.setLayoutParams(lp);

        ImageView iv = new ImageView(this);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(15), dp(15)));
        iv.setImageResource(iconRes);
        iv.setColorFilter(col);
        box.addView(iv);

        TextView tv = new TextView(this);
        tv.setText(String.valueOf(n));
        tv.setTextSize(12f);
        tv.setTextColor(col);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(4);
        tv.setLayoutParams(tlp);
        box.addView(tv);

        bar.addView(box);
    }

    private static String joinNames(JSONArray arr) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, "");
            if (s.isEmpty()) continue;
            if (sb.length() > 0) sb.append('、');
            sb.append(s);
        }
        return sb.toString();
    }

    /** QQ空间 · 个人信息头：头像 | 昵称 / 个签 / QQ号（上→下的顺序）。 */
    private void addQzoneHeader() {
        final String u = myUin();
        if (u == null || u.isEmpty()) return;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(4), dp(4), dp(8));

        ImageView av = new ImageView(this);
        av.setBackgroundResource(R.drawable.bg_avatar_plugin);
        av.setClipToOutline(true);
        av.setScaleType(ImageView.ScaleType.CENTER_CROP);
        av.setContentDescription(getString(R.string.qzone_avatar_cd));
        av.setLayoutParams(new LinearLayout.LayoutParams(dp(64), dp(64)));
        ImgLoader.load(av, "https://q1.qlogo.cn/g?b=qq&nk=" + u + "&s=100");
        row.addView(av);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(14);
        col.setLayoutParams(clp);

        // 昵称
        String nick = qzoneNick(u);
        TextView name = new TextView(this);
        name.setText(nick.isEmpty() ? u : nick);
        name.setTextSize(18f);
        name.setTextColor(getResources().getColor(R.color.txt));
        name.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(name);

        // 个签
        String sig = latestSignature(u);
        if (!sig.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(sig);
            tv.setTextSize(13f);
            tv.setTextColor(getResources().getColor(R.color.sub));
            tv.setMaxLines(2);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tv.setPadding(0, dp(2), 0, 0);
            col.addView(tv);
        }

        // QQ号
        TextView uinTv = new TextView(this);
        uinTv.setText("QQ " + u);
        uinTv.setTextSize(12f);
        uinTv.setTextColor(getResources().getColor(R.color.sub));
        uinTv.setPadding(0, dp(2), 0, 0);
        col.addView(uinTv);

        row.addView(col);
        ThemeTint.apply(row, ThemeManager.palette(this));
        signList.addView(row);
    }

    private String latestSignature(String u) {
        try {
            JSONObject root = SignStore.readUinOf(this, SignStore.LEGACY, u);
            if (root == null) return "";
            JSONArray items = root.optJSONArray("items");
            if (items == null || items.length() == 0) return "";
            JSONObject o = items.optJSONObject(0);
            return o == null ? "" : PanelI18n.decodeEmoji(this, o.optString("text", ""));
        } catch (Throwable t) {
            return "";
        }
    }

    /** 单条说说的菜单（长按卡片）：导出这条说说。 */
    private void showQzoneItemMenu(final JSONObject item) {
        ActionSheet.show(this, null,
                ActionSheet.Item.of(getString(R.string.qzone_export_one), new Runnable() {
                    @Override public void run() { exportQzoneItem(item); }
                }));
    }

    private void exportQzoneItem(JSONObject item) {
        final String u = myUin();
        QzoneExport.exportOne(this, u, item, new QzoneExport.Cb() {
            @Override public void onProgress(int done, int total) {}
            @Override public void onDone(final String dir, String zip, int ok, int fail) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(SignHistoryActivity.this,
                                getString(R.string.qzone_exported, dir), Toast.LENGTH_LONG).show();
                    }
                });
            }
            @Override public void onError(final String message) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(SignHistoryActivity.this,
                                getString(R.string.qzone_export_failed), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    /** QQ空间 · 全部导出：文件夹（说说.html / 说说.json / 资料.md / media）+ zip。 */
    private void exportQzone() {
        final String u = myUin();
        Toast.makeText(this, getString(R.string.qzone_exporting), Toast.LENGTH_SHORT).show();
        QzoneExport.exportAll(this, u, new QzoneExport.Cb() {
            @Override public void onProgress(int done, int total) {}
            @Override public void onDone(final String dir, String zip, int ok, int fail) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(SignHistoryActivity.this,
                                fail > 0 ? getString(R.string.qzone_export_partial, dir, fail)
                                        : getString(R.string.qzone_exported, dir),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
            @Override public void onError(final String message) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(SignHistoryActivity.this,
                                getString(R.string.qzone_export_failed), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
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