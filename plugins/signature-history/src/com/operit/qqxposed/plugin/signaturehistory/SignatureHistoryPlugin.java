package com.operit.qqxposed.plugin.signaturehistory;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import com.operit.qqxposed.api.PluginContext;
import com.operit.qqxposed.api.QqPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 历史个签抓取。
 *
 * 测试基准：QQ 9.3.95。这里调用的是 QQ 私有类 / 方法 / 字段，QQ 更新后可能变化；
 * 启动时会记录当前 QQ 版本并提示是否偏离测试基准，不会仅因版本不同就强行阻止加载。
 * 协议（QQ 9.3.95 反编译确认）：
 *   请求：OidbSvc.0xde8_1 <- SignatureHandler.R2(toUin, 0, endTime)
 *   响应：SignatureHandler.Z2 解 RspBody -> notifyUI(13, ok, RspGetHistorySig)
 *   HistorySignItem: richStatus(文本/时间/feedsId) + commentItemList(user.b=昵称, content)
 *                    + likeItemList(a.a.b=昵称) + totalLikeNum
 *
 * 抓取任务串行排队（一次只有一个请求在途，响应归属当前 job）：
 *   - 工作台“下载”按钮 → 读 target_uin（可多个；留空则抓自己），一律全量抓取
 *   - 每次抓取直接抛弃旧数据、清零落盘并从 0 开始计数
 *   只由按钮/输入触发，启动时不自动抓。
 * 落盘：files/qqxw/signature_history_<uin>.json（自己同时写 legacy signature_history.json）
 * putData 同 key 推给壳。
 */
public class SignatureHistoryPlugin implements QqPlugin {

    private static final String PROCESS_MAIN = "com.tencent.mobileqq";
    private static final String HANDLER_CLASS = "com.tencent.mobileqq.app.SignatureHandler";
    private static final int MAX_TRIES = 15;
    private static final long RETRY_MS = 2000L;

    private PluginContext ctx;
    private Handler main;
    private Handler poller; // 跨进程轮询放后台，不占 QQ 主线程
    private Handler pub;    // 上报 _progress/_queue 专用线程（绝不能在持有插件锁时做 IPC）
    private int reqSeq;
    private long notBefore;

    private static final int MAX_PAGES = 500;
    private static final int MAX_STAGNANT_PAGES = 3;
    private static final long PAGE_GAP_MS = 400L;

    private String selfUin = "";
    private String lastAct = "0";
    private String lastFetchAct = "0";
    private String lastBatchAct = "0";
    private String lastStopAct = "0";
    private String lastDumpAct = "0";

    // ------------------------------------------------------------ job queue

    private static final class Job {
        String uin;      // "" = 自己（第一次请求时解析）
        Job(String uin) { this.uin = uin; }
    }

    private final ArrayDeque<Job> queue = new ArrayDeque<Job>();
    private Job current;
    private boolean jobLoaded;
    private final Map<String, JSONObject> items = new LinkedHashMap<String, JSONObject>();
    private int tries;
    private boolean requested;
    private int pages;
    private int stagnantPages;
    private long endTime = Integer.MAX_VALUE;

    @Override
    public String id() {
        return "signature-history";
    }

    @Override
    public void onLoad(PluginContext ctx) {
        this.ctx = ctx;
        if (!PROCESS_MAIN.equals(ctx.processName())) {
            return;
        }
        main = new Handler(Looper.getMainLooper());
        android.os.HandlerThread th = new android.os.HandlerThread("qxw-sig-poll");
        th.start();
        poller = new Handler(th.getLooper());
        android.os.HandlerThread th2 = new android.os.HandlerThread("qxw-sig-pub");
        th2.start();
        pub = new Handler(th2.getLooper());
        logTargetCompatibility();
        hookNotify();
        lastAct = ctx.getConfig("_scan_done", "0");
        lastFetchAct = ctx.getConfig("_fetch_seen", "0");
        lastBatchAct = ctx.getConfig("_batch_seen", "0");
        lastStopAct = ctx.getConfig("_stop_seen", "0");
        lastDumpAct = ctx.getConfig("_dump_seen", "0");
        // 上次进程死掉时可能留下 _queue/_progress → 清掉，别让 UI 一直转圈
        ctx.setConfig("_queue", "");
        ctx.setConfig("_progress", "");
        ctx.log("signature-history loaded (always full fetch, discard old)");
        startCommandPoll();
    }

    private void logTargetCompatibility() {
        try {
            Application app = ctx.hostApp();
            if (app == null) {
                ctx.log("QQ version unavailable; tested baseline is 9.3.95");
                return;
            }
            android.content.pm.PackageInfo info = app.getPackageManager()
                    .getPackageInfo(PROCESS_MAIN, 0);
            String version = info.versionName == null ? "unknown" : info.versionName;
            if ("9.3.95".equals(version)) {
                ctx.log("QQ " + version + " matches the signature-history test baseline");
            } else {
                ctx.log("compatibility warning: QQ " + version
                        + " is not verified; signature-history private APIs may have changed (baseline 9.3.95)");
            }
        } catch (Throwable t) {
            ctx.log("QQ version check unavailable; tested baseline is 9.3.95: " + t);
        }
    }

    // ------------------------------------------------------------ command poll

    /** 工作台写入的命令（SharedPreferences 里 _act_* 时间戳）→ 触发抓取。 */
    private void startCommandPoll() {
        poller.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    String act = ctx.getConfig("_act_scan", "0");
                    if (act != null && !act.equals(lastAct)) {
                        lastAct = act;
                        ctx.setConfig("_scan_done", act);
                        ctx.log("legacy scan requested (forced full)");
                        enqueue("");
                    }
                    // 面板「下载」按钮：读 target_uin（可多个，逗号/分号/空白分隔；留空抓自己）→ 一律全量抓
                    String da = ctx.getConfig("_act_dump", "0");
                    if (da != null && !da.equals(lastDumpAct)) {
                        lastDumpAct = da;
                        ctx.setConfig("_dump_seen", da);
                        String raw = ctx.getConfig("target_uin", "");
                        if (raw != null && !raw.trim().isEmpty()) {
                            ctx.log("panel dump requested: " + raw);
                            boolean any = false;
                            for (String u : raw.trim().split("[,，;；\\s]+")) {
                                String uu = u.trim();
                                if (uu.matches("\\d{5,12}")) {
                                    enqueue(uu);
                                    any = true;
                                }
                            }
                            if (!any) enqueue("");
                        } else {
                            ctx.log("panel dump requested (empty target_uin -> self)");
                            enqueue("");
                        }
                    }
                    String fa = ctx.getConfig("_act_fetch_uin", "0");
                    if (fa != null && !fa.equals(lastFetchAct)) {
                        lastFetchAct = fa;
                        ctx.setConfig("_fetch_seen", fa);
                        String tu = ctx.getConfig("_act_target_uin", "");
                        if (tu != null && tu.matches("\\d{5,12}")) {
                            ctx.log("target fetch requested uin=" + tu);
                            enqueue(tu);
                        }
                    }
                    String ba = ctx.getConfig("_act_batch", "0");
                    if (ba != null && !ba.equals(lastBatchAct)) {
                        lastBatchAct = ba;
                        ctx.setConfig("_batch_seen", ba);
                        String list = ctx.getConfig("_act_batch_uins", "");
                        if (list != null && !list.isEmpty()) {
                            ctx.log("batch refresh requested: " + list);
                            for (String u : list.split("[,，;；\\s]+")) {
                                String uu = u.trim();
                                if (uu.matches("\\d{5,12}")) enqueue(uu);
                            }
                        }
                    }
                    String sa = ctx.getConfig("_act_stop", "0");
                    if (sa != null && !sa.equals(lastStopAct)) {
                        lastStopAct = sa;
                        ctx.setConfig("_stop_seen", sa);
                        ctx.log("stop requested");
                        stopAll();
                    }
                } catch (Throwable t) {
                    ctx.log("poll scan cmd error: " + t);
                }
                poller.postDelayed(this, 300L);
            }
        }, 300L);
    }

    // ------------------------------------------------------------ hook

    private void hookNotify() {
        try {
            ctx.hook("com.tencent.mobileqq.app.BusinessHandler", "notifyUI",
                    new Class<?>[]{int.class, boolean.class, Object.class},
                    new PluginContext.Hook() {
                        @Override public void after(PluginContext.HookParam p) {
                            try {
                                Object[] args = p.args();
                                int type = (Integer) args[0];
                                if (type != 13) return;
                                Object data = args[2];
                                if (data == null) return;
                                if (!"RspGetHistorySig".equals(data.getClass().getSimpleName())) return;
                                onHistoryRsp(data);
                            } catch (Throwable t) {
                                ctx.log("notify hook error: " + t);
                            }
                        }
                    });
            ctx.log("hooked notifyUI");
        } catch (Throwable t) {
            ctx.log("hook notifyUI failed: " + t);
        }
    }

    // ------------------------------------------------------------ queue / fetch

    private synchronized void enqueue(String uin) {
        if (uin == null) uin = "";
        if (uin.isEmpty() && !selfUin.isEmpty()) uin = selfUin;
        if (current != null && current.uin.equals(uin)) return;
        for (Job j : queue) {
            if (j.uin.equals(uin)) return;
        }
        queue.add(new Job(uin));
        pumpLocked();
    }

    private synchronized void pumpLocked() {
        if (current == null && !queue.isEmpty()) {
            current = queue.poll();
            jobLoaded = false;
            items.clear();
            tries = 0;
            requested = false;
            pages = 0;
            stagnantPages = 0;
            endTime = Integer.MAX_VALUE;
            // 一律全量：立刻抛弃旧数据、清零落盘并从 0 开始计数
            if (!current.uin.isEmpty()) {
                zeroStore(current.uin);
                jobLoaded = true;
            }
            postConfig("_progress", current.uin + ":0:0:" + System.currentTimeMillis());
            main.postDelayed(new Runnable() {
                @Override public void run() { tryFetch(); }
            }, Math.max(300L, notBefore - System.currentTimeMillis()));
        }
        publishQueueLocked();
    }

    /**
     * 把「当前 + 排队」的 uin 列表写给工作台（_queue，逗号分隔，空 = 空闲）。
     * 列表页 / 详情页用它判断哪一行还在刷新，取代原来的 _last_fetch 单槽 + 60s 超时。
     */
    private void publishQueueLocked() {
        StringBuilder sb = new StringBuilder();
        if (current != null) sb.append(current.uin);
        for (Job j : queue) {
            if (sb.length() > 0) sb.append(',');
            sb.append(j.uin);
        }
        postConfig("_queue", sb.toString());
    }

    /** 每拿到一条就上报已得条数（全量时从 0 匀速爬升的源头）。 */
    private void publishProgress(String uin) {
        postConfig("_progress", uin + ":" + items.size() + ":" + pages
                + ":" + System.currentTimeMillis());
    }

    /**
     * 所有上报都丢到 pub 线程去做，调用者可能在 synchronized 里（onHistoryRsp / pumpLocked）。
     * 之前直接在这里 ctx.setConfig（跨进程 IPC）→ provider 不响应时锁不释放，
     * QQ 主线程的 synchronized 超时回调被堵住 → 整个抓取永久卡死（06:43 那次就是这样）。
     */
    private void postConfig(final String key, final String value) {
        Handler h = pub;
        if (h == null) return;
        h.post(new Runnable() {
            @Override public void run() {
                try { ctx.setConfig(key, value); } catch (Throwable ignored) {}
            }
        });
    }

    /** putData 也是跨进程 IPC，同样不能在持锁时做。 */
    private void postPutData(final String key, final String value) {
        Handler h = pub;
        if (h == null) return;
        h.post(new Runnable() {
            @Override public void run() {
                try { ctx.putData(key, value); } catch (Throwable ignored) {}
            }
        });
    }

    private synchronized void tryFetch() {
        if (current == null || requested) return;
        try {
            Class<?> mobileQQCls = Class.forName("mqq.app.MobileQQ", false, ctx.hostClassLoader());
            Field f = mobileQQCls.getDeclaredField("sMobileQQ");
            f.setAccessible(true);
            Object mobileQQ = f.get(null);
            Object app = mobileQQ == null ? null : readField(mobileQQ, "mAppRuntime");
            if (app == null) {
                retryLater();
                return;
            }
            if (selfUin.isEmpty() || current.uin.isEmpty()) {
                Object uinObj = call(app, "getCurrentAccountUin");
                String u = uinObj == null ? "" : String.valueOf(uinObj);
                if (u.isEmpty() || "0".equals(u)) {
                    retryLater();
                    return;
                }
                selfUin = u;
                if (current.uin.isEmpty()) {
                    current.uin = u;
                    publishQueueLocked(); // 空 uin 时 _queue 里是空串，解析出来后要重发
                }
            }
            String uin = current.uin;
            if (!jobLoaded) {
                // 一律抛弃旧数据，直接清零落盘并从 0 计数
                zeroStore(uin);
                jobLoaded = true;
            }
            Object handler = call(app, "getBusinessHandler", HANDLER_CLASS);
            if (handler == null) {
                retryLater();
                return;
            }
            Method m = handler.getClass().getMethod("R2", long.class, int.class, int.class);
            m.invoke(handler, Long.parseLong(uin), 0, (int) Math.min(endTime, Integer.MAX_VALUE));
            requested = true;
            final int seq = ++reqSeq;
            ctx.log("requested uin=" + uin + " endTime=" + endTime);
            main.postDelayed(new Runnable() {
                @Override public void run() {
                    synchronized (SignatureHistoryPlugin.this) {
                        if (seq == reqSeq && requested) { // 旧请求的超时器直接作废
                            ctx.log("no response, retry same page uin="
                                    + (current == null ? "?" : current.uin));
                            requested = false;
                            tries++;
                            if (tries >= MAX_TRIES) {
                                notBefore = System.currentTimeMillis() + 15000L; // 等迟到的回包过去
                                abortJob("timeout");
                                return;
                            }
                            final int retrySeq = ++reqSeq;
                            long delay = Math.min(6000L, RETRY_MS * Math.min(tries, 3));
                            main.postDelayed(new Runnable() {
                                @Override public void run() {
                                    synchronized (SignatureHistoryPlugin.this) {
                                        if (retrySeq == reqSeq && current != null && !requested) tryFetch();
                                    }
                                }
                            }, delay);
                        }
                    }
                }
            }, 10000L);
        } catch (Throwable t) {
            ctx.log("fetch error: " + t);
            retryLater();
        }
    }

    private void retryLater() {
        tries++;
        if (tries >= MAX_TRIES) {
            ctx.log("give up fetch after " + tries + " tries");
            abortJob("retry limit");
            return;
        }
        final int retrySeq = ++reqSeq;
        main.postDelayed(new Runnable() {
            @Override public void run() {
                synchronized (SignatureHistoryPlugin.this) {
                    if (retrySeq == reqSeq && current != null && !requested) tryFetch();
                }
            }
        }, RETRY_MS);
    }

    private synchronized void abortJob(String why) {
        ctx.log("fetch abort (" + why + ") uin=" + (current == null ? "?" : current.uin));
        Job c = current;
        current = null;
        requested = false;
        jobLoaded = false;
        reqSeq++;
        if (c != null && !c.uin.isEmpty()) {
            try {
                if (!items.isEmpty()) saveStore(c.uin);
                postConfig("_last_fetch", c.uin + ":" + items.size() + ":" + System.currentTimeMillis());
            } catch (Throwable t) { ctx.log("abort finalize error: " + t); }
        }
        pumpLocked();
    }

    /** 用户点「停止刷新」：清空队列与当前 job，先把已抓到的新内容收尾。 */
    private synchronized void stopAll() {
        queue.clear();
        Job c = current;
        current = null;
        requested = false;
        jobLoaded = false;
        reqSeq++; // 让在途请求的超时器 / 迟到回包全部作废
        if (c != null && !c.uin.isEmpty() && !items.isEmpty()) {
            try {
                saveStore(c.uin);
            } catch (Throwable t) { ctx.log("stop finalize error: " + t); }
        }
        postConfig("_queue", "");
        postConfig("_progress", "");
    }

    // ------------------------------------------------------------ response

    private synchronized void onHistoryRsp(Object rsp) {
        if (current == null || !requested) {
            ctx.log("rsp with no active job, ignore");
            return;
        }
        try {
            requested = false;
            int ret = toInt(readField(rsp, "resultFieldNumber"));
            if (ret != 0) {
                tries++;
                ctx.log("history rsp uin=" + current.uin + " ret=" + ret + " tries=" + tries + "/" + MAX_TRIES);
                if (tries >= MAX_TRIES) {
                    abortJob("ret=" + ret);
                    return;
                }
                final int retrySeq = ++reqSeq;
                long delay = Math.min(6000L, RETRY_MS * Math.min(tries, 3));
                main.postDelayed(new Runnable() {
                    @Override public void run() {
                        synchronized (SignatureHistoryPlugin.this) {
                            if (retrySeq == reqSeq && current != null && !requested) tryFetch();
                        }
                    }
                }, delay);
                return;
            }
            tries = 0;
            Object overObj = readField(rsp, "over");
            boolean over = Boolean.TRUE.equals(overObj);
            Object listObj = readField(rsp, "historySignItems");
            int got = listObj instanceof List ? ((List<?>) listObj).size() : -1;
            int added = 0;
            int needRefresh = 0;
            long minTime = Long.MAX_VALUE;

            if (listObj instanceof List) {
                for (Object it : (List<?>) listObj) {
                    Object rs = readField(it, "richStatus");
                    if (rs == null) continue;
                    String text = plainText(rs);
                    long t = toLong(readField(rs, "time"));
                    if (t > 0 && t < minTime) minTime = t; // 无文字条目也要推进翻页
                    if (text == null || text.isEmpty()) continue;
                    Object fid = readField(rs, "feedsId");
                    String feedsId = fid == null ? "" : String.valueOf(fid);

                    JSONObject o = new JSONObject();
                    o.put("text", text);
                    o.put("time", t);
                    o.put("feedsId", feedsId);
                    o.put("capturedAt", System.currentTimeMillis());

                    // 点赞
                    JSONArray likes = new JSONArray();
                    Object likeList = readField(it, "likeItemList");
                    if (likeList instanceof List) {
                        for (Object li : (List<?>) likeList) {
                            String nm = displayName(readField(li, "a"));
                            if (nm != null && !nm.isEmpty()) likes.put(nm);
                        }
                    }
                    o.put("likes", likes);
                    o.put("totalLikeNum", toLong(readField(it, "totalLikeNum")));

                    // 评论
                    JSONArray comments = new JSONArray();
                    Object cList = readField(it, "commentItemList");
                    if (cList instanceof List) {
                        for (Object ci : (List<?>) cList) {
                            String content = str(readField(ci, "content"));
                            if (content == null) continue;
                            JSONObject co = new JSONObject();
                            String uname = displayName(readField(ci, "user"));
                            co.put("user", uname == null ? "" : uname);
                            co.put("text", content);
                            comments.put(co);
                        }
                    }
                    o.put("comments", comments);
                    o.put("v", 2);

                    String key = !feedsId.isEmpty() ? feedsId : (t + "|" + text);
                    JSONObject old = items.get(key);
                    if (old == null) added++;
                    else if (old.optInt("v", 0) < 2) needRefresh++;
                    items.put(key, o);
                    // 抓到一条就立刻把「已抓条数」报给工作台（不是等整页/整轮抓完）
                    publishProgress(current.uin);
                }
            }
            // 每抓到一页就落盘（含全量）→ 详情页个签逐步出现，直到刷新完成
            saveStore(current.uin);
            publishProgress(current.uin);               // 每页上报进度 → UI 数字匀速爬升
            ctx.log("history rsp uin=" + current.uin + " ret=" + ret + " over=" + over
                    + " got=" + got + " total=" + items.size() + " added=" + added
                    + " needRefresh=" + needRefresh);

            boolean stop = over || got <= 0;
            long nextEnd = endTime;
            if (!stop && minTime != Long.MAX_VALUE) {
                if (minTime < endTime) {
                    // 使用 minTime 而不是 minTime - 1，避免漏掉同秒多条个签（已按 key 去重）
                    nextEnd = minTime;
                    stagnantPages = (added == 0) ? (stagnantPages + 1) : 0;
                } else {
                    // 边界时间没推进：先减 1 跨过同一秒，若连续无新增再停
                    nextEnd = minTime - 1;
                    stagnantPages = (added == 0) ? (stagnantPages + 1) : 0;
                }
                if (stagnantPages >= MAX_STAGNANT_PAGES) {
                    ctx.log("history stop: stagnant pages=" + stagnantPages + " at endTime=" + nextEnd);
                    stop = true;
                }
            }
            if (!stop && pages < MAX_PAGES && minTime != Long.MAX_VALUE) {
                pages++;
                endTime = nextEnd;
                requested = false;
                final int nextSeq = ++reqSeq;
                main.postDelayed(new Runnable() {
                    @Override public void run() {
                        synchronized (SignatureHistoryPlugin.this) {
                            if (nextSeq == reqSeq && current != null && !requested) tryFetch();
                        }
                    }
                }, PAGE_GAP_MS);
            } else {
                ctx.log("history fetch done, uin=" + current.uin
                        + " pages=" + pages + " total=" + items.size() + " over=" + over);
                saveStore(current.uin);
                publishProgress(current.uin);
                postConfig("_last_fetch", current.uin + ":" + items.size()
                        + ":" + System.currentTimeMillis());
                current = null;
                requested = false;
                jobLoaded = false;
                pumpLocked(); // 起下一个 job（并发布新的 _queue）
            }
        } catch (Throwable t) {
            ctx.log("parse history rsp error: " + t);
            abortJob("parse error"); // 否则队列永久卡死
        }
    }

    private static String plainText(Object rs) {
        try {
            Object pt = call(rs, "getPlainText");
            if (pt != null) {
                String s = String.valueOf(pt);
                if (!s.isEmpty()) return s;
            }
        } catch (Throwable ignored) {
        }
        Object p = readField(rs, "plainText");
        if (p instanceof List) {
            StringBuilder sb = new StringBuilder();
            for (Object o : (List<?>) p) {
                if (o != null) sb.append(o);
            }
            return sb.toString();
        }
        return null;
    }

    /** comment.bean.b: a=uin, b=昵称 */
    private static String displayName(Object bean) {
        if (bean == null) return null;
        String b = str(readField(bean, "b"));
        if (b != null && !b.isEmpty()) return b;
        return str(readField(bean, "a"));
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    // ------------------------------------------------------------ store

    private File qqxwDir() {
        File base = ctx.filesDir();
        if (base == null) {
            Application app = ctx.hostApp();
            if (app != null) base = app.getFilesDir();
        }
        if (base == null) throw new IllegalStateException("no filesDir from context");
        return new File(base, "qqxw");
    }

    private File perUinFile(String uin) {
        return new File(qqxwDir(), "signature_history_" + uin + ".json");
    }

    private File legacyFile() {
        return new File(qqxwDir(), "signature_history.json");
    }

    /** 全量刷新开始时清零：文件/putData 写 count=0 空列表 → 详情页变空白。 */
    private void zeroStore(String uin) {
        try {
            JSONObject root = new JSONObject();
            root.put("uin", uin);
            root.put("updatedAt", System.currentTimeMillis());
            root.put("count", 0);
            root.put("items", new JSONArray());
            String text = root.toString();
            writeFile(perUinFile(uin), text);
            boolean isSelf = !selfUin.isEmpty() && uin.equals(selfUin);
            if (isSelf) writeFile(legacyFile(), text);
            postPutData("signature_history_" + uin, text);
            if (isSelf) postPutData("signature_history", text);
        } catch (Throwable t) {
            ctx.log("zero store error: " + t);
        }
    }

    private void saveStore(String uin) {
        try {
            JSONObject root = new JSONObject();
            JSONArray arr = new JSONArray();
            // 按时间倒序（新→旧）落盘：items 是 LinkedHashMap，新抓到的条目只会 append 到尾部，
            // 不排序就会乱序（老数据在前、新条目沉底）。
            List<JSONObject> sorted = new ArrayList<JSONObject>(items.values());
            Collections.sort(sorted, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    long ta = a.optLong("time", 0L);
                    long tb = b.optLong("time", 0L);
                    if (ta != tb) return ta > tb ? -1 : 1;
                    return a.optString("feedsId", "").compareTo(b.optString("feedsId", ""));
                }
            });
            for (JSONObject o : sorted) arr.put(o);
            root.put("uin", uin);
            root.put("updatedAt", System.currentTimeMillis());
            root.put("count", items.size());
            root.put("items", arr);
            String text = root.toString();

            File dir = qqxwDir();
            if (dir != null && !dir.exists()) dir.mkdirs();

            writeFile(perUinFile(uin), text);
            boolean isSelf = !selfUin.isEmpty() && uin.equals(selfUin);
            if (isSelf) writeFile(legacyFile(), text);

            postPutData("signature_history_" + uin, text);
            if (isSelf) postPutData("signature_history", text);
            ctx.log("saved uin=" + uin + " " + items.size() + " items"
                    + (isSelf ? " (self)" : ""));
        } catch (Throwable t) {
            ctx.log("save store error: " + t);
        }
    }

    private static void writeFile(File f, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        try {
            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
            }
            if (tmp.renameTo(f)) return;
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            if (tmp.renameTo(f)) return;
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(bytes);
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ util

    private static Object readField(Object o, String name) {
        Class<?> c = o.getClass();
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static Object call(Object o, String name, Object... args) throws Exception {
        Class<?> c = o.getClass();
        while (c != null) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(name)) continue;
                if (m.getParameterTypes().length != args.length) continue;
                m.setAccessible(true);
                return m.invoke(o, args);
            }
            c = c.getSuperclass();
        }
        throw new NoSuchMethodException(name);
    }

    private static int toInt(Object o) {
        if (o instanceof Number) return ((Number) o).intValue();
        try { return Integer.parseInt(String.valueOf(o)); } catch (Throwable t) { return -1; }
    }

    private static long toLong(Object o) {
        if (o instanceof Number) return ((Number) o).longValue();
        try { return Long.parseLong(String.valueOf(o)); } catch (Throwable t) { return 0L; }
    }
}