package com.operit.qqxposed.workbench;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 历史个签 · QQ 列表页：输入 QQ 号 → 提交抓取 → 点条目进详情。
 *
 * 下拉刷新：一键重抓所有已存 QQ。刷新状态以插件的 _queue（当前+排队 uin）为准，
 * 条数以插件每页上报的 _progress 为准（全量从 0 重数 → 数字匀速爬升）。
 * 行只建一次，之后原地改数字 / 圆环，不整表重建（整表重建会把数字动画和圆环旋转打断）。
 */
public class SignatureAccountsActivity extends ThemedActivity {

    /** 页面配置（按 extra "page" 选择：signature 默认 / qzone）。 */
    private String pluginId = "signature-history";
    private String accountsKey = SignStore.ACCOUNTS;
    private String dataPrefix = SignStore.LEGACY;
    private int resTitle = R.string.sign_title;
    private int resCount = R.string.accounts_count;
    private int resEmpty = R.string.accounts_empty;
    private String customTitle;
    private String customEmpty;
    /** 读真实条数的节奏：60ms 一次，每次显示值最多 +1 → 匀速、每个数字都过一遍 */
    private static final long POLL_MS_ACTIVE = 250L;
    private static final long POLL_MS_IDLE = 1500L;
    private String cmdFetchOne = "fetch_uin";
    private String cmdFetchAll = "batch";
    private String cmdStop = "stop";
    /** 数据文件 stat 比较贵，每 5 个 tick 做一次（500ms） */
    private static final int STAMP_EVERY = 5;
    /** 下拉后插件最多 1.2s 才读到命令，这段空窗里别急着把「刷新中」判成结束 */
    private static final long GRACE_MS = 3000L;
    /** 队列在但一直没有新进度（插件卡死）时兜底收尾 */
    private static final long STALL_MS = 180000L;

    private EditText uinInput;
    private LinearLayout accountList;
    private TextView accountEmpty;
    private TextView stopBtn;
    private PtrLayout ptr;

    private final List<String> accounts = new ArrayList<String>();
    private String selfUin = "";
    private String stamp = "";
    private final Map<String, Integer> storedCount = new HashMap<String, Integer>();

    /** 正在刷新的 QQ 号（插件 _queue 为准，下拉瞬间先乐观写入） */
    private final Set<String> refreshing = new LinkedHashSet<String>();
    /** 本次抓取已拿到的条数（插件 _progress） */
    private final Map<String, Integer> progressCount = new HashMap<String, Integer>();
    private final Map<String, RowHolder> rows = new HashMap<String, RowHolder>();

    private long pullAt;
    private long stopGuardUntil;   // 刚点「停止」后的一小段时间里忽略残余队列，别又把 spinner 点亮
    private long lastBeatAt;
    private boolean sawQueue;
    private String lastQueue = "";
    private long lastProgressTs;
    private int stampTick;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            tick();
            boolean busy = !refreshing.isEmpty() || System.currentTimeMillis() < stopGuardUntil;
            handler.postDelayed(this, busy ? POLL_MS_ACTIVE : POLL_MS_IDLE);
        }
    };

    /** 一行里会被原地改的东西。 */
    private static final class RowHolder {
        View row;
        View content;
        FrameLayout slot;
        TextView tvSub;
        RingSpinner spinner;
        int displayed = -1;   // 屏幕上显示的条数（每 tick 最多 +1，匀速）
        int target = -1;      // 真实条数（插件 _progress / 数据文件）
        String lastText;      // 上一次 setText 的内容，没变就不刷
        boolean busyText;
        boolean busy;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sign_accounts);
        String pg = getIntent() == null ? null : getIntent().getStringExtra("page");
        if ("qzone".equals(pg)) {
            pluginId = "qzone-dump";
            accountsKey = "qzone_accounts";
            dataPrefix = "qzone_mood";
            resTitle = R.string.qzone_title;
            resCount = R.string.qzone_count;
            resEmpty = R.string.qzone_empty;
        } else if ("anonymous".equals(pg)) {
            pluginId = "anonymous-qa";
            accountsKey = "anonymous_accounts";
            dataPrefix = "anonymous_qa";
            resTitle = R.string.anon_title;
            resCount = R.string.anon_count;
            resEmpty = R.string.anon_empty;
        }
        if (getIntent() != null) {
            String exPid = getIntent().getStringExtra("pluginId");
            String exAcc = getIntent().getStringExtra("accountsKey");
            String exDp = getIntent().getStringExtra("dataPrefix");
            String exTitle = getIntent().getStringExtra("titleText");
            String exEmpty = getIntent().getStringExtra("emptyText");
            String exHint = getIntent().getStringExtra("idLabel");
            String exCmdOne = getIntent().getStringExtra("cmdFetchOne");
            String exCmdAll = getIntent().getStringExtra("cmdFetchAll");
            String exCmdStop = getIntent().getStringExtra("cmdStop");
            if (exCmdOne != null && !exCmdOne.isEmpty()) cmdFetchOne = exCmdOne;
            if (exCmdAll != null && !exCmdAll.isEmpty()) cmdFetchAll = exCmdAll;
            if (exCmdStop != null && !exCmdStop.isEmpty()) cmdStop = exCmdStop;
            if (exPid != null && !exPid.isEmpty()) pluginId = exPid;
            if (exAcc != null && !exAcc.isEmpty()) accountsKey = exAcc;
            if (exDp != null && !exDp.isEmpty()) dataPrefix = exDp;
            if (exTitle != null && !exTitle.isEmpty()) customTitle = exTitle;
            if (exEmpty != null && !exEmpty.isEmpty()) customEmpty = exEmpty;
            uinInput = findViewById(R.id.uinInput);
            if (uinInput != null && exHint != null && !exHint.isEmpty()) uinInput.setHint(exHint);
        }
        TextView acctTitle = findViewById(R.id.acctTitle);
        if (acctTitle != null) {
            if (customTitle != null) acctTitle.setText(customTitle);
            else acctTitle.setText(resTitle);
        }
        if (uinInput == null) uinInput = findViewById(R.id.uinInput);
        uinInput.setBackground(ThemeTint.fieldBackground(this, ThemeManager.palette(this)));
        accountList = findViewById(R.id.accountList);
        accountEmpty = findViewById(R.id.accountEmpty);
        if (customEmpty != null) accountEmpty.setText(customEmpty);
        else accountEmpty.setText(resEmpty);

        // 把 XML 里的 ScrollView 塞进下拉刷新容器
        FrameLayout ptrHost = findViewById(R.id.ptrHost);
        ScrollView scroll = findViewById(R.id.accountScroll);
        ptrHost.removeAllViews();
        ptr = new PtrLayout(this);
        ptr.setContentView(scroll);
        ptrHost.addView(ptr, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        ptr.setOnRefreshListener(new PtrLayout.OnRefreshListener() {
            @Override public void onRefresh() { beginRefreshAll(); }
        });

        findViewById(R.id.backBtn).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        findViewById(R.id.moreBtn).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                PtrLayout.ConfigUi.show(SignatureAccountsActivity.this, new Runnable() {
                    @Override public void run() { ptr.loadConfig(); }
                });
            }
        });
        stopBtn = findViewById(R.id.stopBtn);
        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { stopRefresh(); }
        });
        findViewById(R.id.fetchBtn).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { submit(); }
        });
        uinInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    submit();
                    return true;
                }
                return false;
            }
        });

        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ptr != null) ptr.loadConfig();
        load();
        tick();
        handler.postDelayed(poll, refreshing.isEmpty() ? POLL_MS_IDLE : POLL_MS_ACTIVE);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poll);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void load() {
        accounts.clear();
        accounts.addAll(SignStore.accountsOf(this, accountsKey));
        selfUin = SignStore.selfUinOf(this, dataPrefix);
        if (accounts.isEmpty() && !selfUin.isEmpty()) {
            accounts.add(selfUin);
            SignStore.saveAccountsOf(this, accountsKey, accounts);
        }
        rebuildList();
    }

    private String dataStamp() {
        StringBuilder sb = new StringBuilder();
        java.io.File[] fs = SignStore.dataDir(this).listFiles();
        if (fs != null) for (java.io.File f : fs) sb.append(f.getName()).append(f.lastModified()).append(f.length());
        return sb.toString();
    }

    private void reloadCounts() {
        for (String u : accounts) {
            storedCount.put(u, SignStore.count(SignStore.readUinOf(this, dataPrefix, u)));
        }
    }

    // ------------------------------------------------------------ 列表（只建一次）

    private void rebuildList() {
        rows.clear();
        accountList.removeAllViews();
        accountEmpty.setVisibility(accounts.isEmpty() ? View.VISIBLE : View.GONE);
        stamp = dataStamp();
        reloadCounts();
        LayoutInflater inf = LayoutInflater.from(this);
        for (final String uin : accounts) {
            View row = inf.inflate(R.layout.item_account, accountList, false);
            RowHolder h = new RowHolder();
            h.row = row;
            h.content = row.findViewById(R.id.accountContent);
            h.slot = row.findViewById(R.id.spinSlot);
            TextView tvUin = row.findViewById(R.id.accountUin);
            h.tvSub = row.findViewById(R.id.accountSub);
            Integer sc = storedCount.get(uin);
            Integer pc0 = progressCount.get(uin);
            boolean busy0 = refreshing.contains(uin);
            // 重建行时直接对齐真实值（刷新中 = 本轮已抓条数，没上报就从 0 起 → 刷新即归零）
            h.displayed = busy0 ? (pc0 == null ? 0 : pc0) : (sc == null ? 0 : sc);
            h.busyText = busy0;
            h.lastText = countText(h.displayed, busy0).toString();
            h.tvSub.setText(h.lastText);
            // 把左侧空档状态一次性摆对：空闲行左移 -36dp 贴左，刷新中行留空档放圆环。
            // 旧代码没初始化 translationX → 默认 0（=刷新中位置）→ 空闲行左边留一大块空白。
            h.busy = busy0;
            h.content.setTranslationX(busy0 ? 0 : -dp(36));
            if (busy0) {
                h.spinner = new RingSpinner(this);
                h.slot.addView(h.spinner,
                        new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
            }
            tvUin.setText(uin);   // 不再给当前登录号加「（我）」后缀
            rows.put(uin, h);

            ThemeTint.apply(row, ThemeManager.palette(this));

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent i = new Intent(SignatureAccountsActivity.this, SignHistoryActivity.class);
                    i.putExtra("uin", uin);
                    i.putExtra("page", pluginId);
                    i.putExtra("dataPrefix", dataPrefix);
                    i.putExtra("pluginId", pluginId);
                    if (customTitle != null && !customTitle.isEmpty()) i.putExtra("titleText", customTitle);
                    startActivity(i);
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    ActionSheet.show(SignatureAccountsActivity.this, uin,
                            ActionSheet.Item.of(getString(R.string.act_refetch), new Runnable() {
                                @Override public void run() { requestFetch(uin); }
                            }),
                            ActionSheet.Item.danger(getString(R.string.act_delete), new Runnable() {
                                @Override public void run() { confirmRemove(uin); }
                            }));
                    return true;
                }
            });
            accountList.addView(row);
        }
        syncRows();
    }

    /** 原地同步：只改圆环开关 / 位移 / 数字，不动 View 结构。 */
    private void syncRows() {
        final int shift = dp(36);
        for (String uin : accounts) {
            RowHolder h = rows.get(uin);
            if (h == null) continue;
            boolean busy = refreshing.contains(uin);
            if (busy != h.busy) {
                h.busy = busy;
                h.content.setTranslationX(busy ? 0 : -shift);
                h.slot.removeAllViews();
                h.spinner = null;
                if (busy) {
                    h.spinner = new RingSpinner(this);
                    FrameLayout.LayoutParams lp =
                            new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER);
                    h.slot.addView(h.spinner, lp);
                }
            }
            Integer pc = progressCount.get(uin);
            Integer sc = storedCount.get(uin);
            // 刷新中的行：以本轮已抓条数为准（还没上报就从 0 起 → 刷新一开始数字就归零、再往上爬）
            int target = busy ? (pc == null ? 0 : pc) : (sc == null ? 0 : sc);
            advanceRow(h, target, busy);
        }
    }

    private CharSequence countText(int count, boolean busy) {
        if (count > 0 || busy) return getString(resCount, count);
        return getString(R.string.accounts_no_data);
    }

    /**
     * 屏幕上的数字只有一个来源：真实条数（插件每抓到一条就写 _progress，这里 100ms 读一次）。
     * 显示值每个 tick 最多 +1 → 匀速、每个数字都过一遍；永远不会超过真实值（不伪造）。
     * target 突然变小（刷新开始归零 / 刷新结束回落到实际值）就直接对齐，免得来回抖。
     */
    private void advanceRow(RowHolder h, int target, boolean busy) {
        if (target < h.displayed) h.displayed = target;
        h.target = target;
        if (h.displayed < target) h.displayed++;
        if (h.busyText != busy) {
            h.busyText = busy;
            h.lastText = null;
        }
        String txt = countText(h.displayed, busy).toString();
        if (!txt.equals(h.lastText)) {
            h.lastText = txt;
            h.tvSub.setText(txt);
        }
    }

    // ------------------------------------------------------------ 抓取

    private boolean moduleActive() {
        return RuntimeInfo.read(this).isActive();
    }

    private void inactiveTip() {
        Snack.show(this, getString(R.string.accounts_inactive_tip), null, null);
    }

    private void submit() {
        String uin = uinInput.getText().toString().trim();
        if (!uin.matches("\\d{5,12}")) {
            toast(getString(R.string.accounts_bad_uin));
            return;
        }
        if (!accounts.contains(uin)) {
            accounts.add(uin);
            SignStore.saveAccountsOf(this, accountsKey, accounts);
            rebuildList();
        }
        uinInput.setText("");
        requestFetch(uin);
    }

    /** 抓单个 QQ。 */
    private boolean requestFetch(String uin) {
        if (!moduleActive()) {
            inactiveTip();
            return false;
        }
        long now = System.currentTimeMillis();
        refreshing.clear();
        refreshing.add(uin);
        pullAt = now;
        lastBeatAt = now;
        sawQueue = false;
        SharedPreferences p = SharePrefs.of(this, "plugin_" + pluginId);
        p.edit()
                .putString("_act_target_uin", uin)
                .putString("_act_" + cmdFetchOne, String.valueOf(now))
                .apply();
        toast(getString(R.string.accounts_submitted, uin));
        syncRows();
        return true;
    }

    /** 下拉刷新：一键重抓所有已存 QQ（插件侧批量队列）。 */
    private void beginRefreshAll() {
        if (accounts.isEmpty()) {
            ptr.setRefreshing(false);
            return;
        }
        if (!moduleActive()) {
            inactiveTip();
            ptr.setRefreshing(false);
            return;
        }
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        refreshing.clear();
        for (String u : accounts) {
            if (sb.length() > 0) sb.append(',');
            sb.append(u);
            refreshing.add(u);
        }
        pullAt = now;
        lastBeatAt = now;
        sawQueue = false;
        SharedPreferences p = SharePrefs.of(this, "plugin_" + pluginId);
        p.edit()
                .putString("_act_batch_uins", sb.toString())
                .putString("_act_" + cmdFetchAll, String.valueOf(now))
                .apply();
        syncRows();
    }

    private static LinkedHashSet<String> parseUins(String q, String self) {
        LinkedHashSet<String> out = new LinkedHashSet<String>();
        // 空队列 = 空闲。旧逻辑把空串映射成「自己」→ 空闲时自己也永远算刷新中（spinner 停不下来）。
        if (q == null || q.trim().isEmpty()) return out;
        for (String s : q.split(",")) {
            String u = s.trim();
            if (u.isEmpty()) continue;
            if (u.matches("\\d{5,12}")) out.add(u);
        }
        return out;
    }

    /**
     * 一次轮询：
     *   _queue     → 哪些 QQ 还在排队 / 在抓（刷新状态的唯一真相）
     *   _progress  → 当前 job 已抓到第几条（驱动数字匀速爬升）
     */
    private void tick() {
        SharedPreferences p = SharePrefs.of(this, "plugin_" + pluginId);
        long now = System.currentTimeMillis();
        boolean beat = false;

        String q = p.getString("_queue", "");
        if (q == null) q = "";
        if (!q.equals(lastQueue)) {
            lastQueue = q;
            beat = true;
        }
        LinkedHashSet<String> busy = parseUins(q, selfUin);
        if (now < stopGuardUntil) busy.clear(); // 刚点停止：忽略残余队列
        if (!busy.isEmpty()) {
            sawQueue = true;
            if (!busy.equals(refreshing)) {
                refreshing.clear();
                refreshing.addAll(busy);
            }
        } else if (!refreshing.isEmpty()) {
            // 队列空了：见过队列说明插件干完了；没见过则等过命令窗口再判结束
            if (sawQueue || now - pullAt > GRACE_MS) {
                refreshing.clear();
                sawQueue = false;
            }
        }

        String pr = p.getString("_progress", "");
        if (pr != null && !pr.isEmpty()) {
            String[] a = pr.split(":");
            if (a.length >= 4) {
                long ts = 0L;
                try { ts = Long.parseLong(a[3]); } catch (Throwable ignored) {}
                if (ts > lastProgressTs) {
                    lastProgressTs = ts;
                    beat = true;
                    int c = 0;
                    try { c = Integer.parseInt(a[1]); } catch (Throwable ignored) {}
                    progressCount.put(a[0], c);
                }
            }
        }
        if (beat) lastBeatAt = now;

        // 数据文件变了才重读条数（stat 比较贵，500ms 一次就够）
        if (++stampTick % STAMP_EVERY == 0) {
            String ns = dataStamp();
            if (!ns.equals(stamp)) {
                stamp = ns;
                reloadCounts();
            }
        }

        // 不在刷新中的 QQ：丢掉它那次抓取的进度值
        for (Iterator<String> it = progressCount.keySet().iterator(); it.hasNext(); ) {
            if (!refreshing.contains(it.next())) it.remove();
        }

        // 插件卡死兜底
        if (!refreshing.isEmpty() && now - lastBeatAt > STALL_MS) {
            refreshing.clear();
            progressCount.clear();
        }

        // 退出再进来时把顶部刷新圆环也接回来（之前只在 pull 时点亮）
        if (!refreshing.isEmpty() && ptr != null && !ptr.isRefreshing()) ptr.setRefreshing(true);
        syncRows();
        if (refreshing.isEmpty() && ptr != null && ptr.isRefreshing()) ptr.setRefreshing(false);
        if (stopBtn != null) stopBtn.setVisibility(refreshing.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** 停止刷新：通知插件清空队列 + 立刻收起本地刷新状态。 */
    private void stopRefresh() {
        SharePrefs.of(this, "plugin_" + pluginId).edit()
                .putString("_act_" + cmdStop, String.valueOf(System.currentTimeMillis()))
                .apply();
        stopGuardUntil = System.currentTimeMillis() + 1500L;
        refreshing.clear();
        progressCount.clear();
        lastQueue = "";
        if (ptr != null) ptr.setRefreshing(false);
        if (stopBtn != null) stopBtn.setVisibility(View.GONE);
        syncRows();
    }

    private void confirmRemove(final String uin) {
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.accounts_remove_title)
                .setMessage(getString(R.string.accounts_remove_msg, uin))
                .setPositiveButton(R.string.accounts_remove_ok, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        accounts.remove(uin);
                        SignStore.saveAccountsOf(SignatureAccountsActivity.this, accountsKey, accounts);
                        rebuildList();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null)
                .show();
        ThemeTint.tintDialog(dlg, this);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}