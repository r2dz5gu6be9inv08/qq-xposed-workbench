package com.operit.qqxposed.plugin.signaturehistory;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import com.operit.qqxposed.api.PluginContext;
import com.operit.qqxposed.api.QqPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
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
 *   - 工作台“扫描”按钮 → 抓自己（增量 / 全量，看 mode）
 *   - 工作台输入 QQ 号 → _act_fetch_uin + _act_target_uin → 抓那个 QQ（全量）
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
    private int reqSeq;
    private long notBefore;

    private static final int MAX_PAGES = 60;
    private String mode = "增量";

    private String selfUin = "";
    private String lastAct = "0";
    private String lastFetchAct = "0";

    // ------------------------------------------------------------ job queue

    private static final class Job {
        String uin;      // "" = 自己（第一次请求时解析）
        boolean full;    // 全量：翻到 over；增量：整页都旧就停
        Job(String uin, boolean full) { this.uin = uin; this.full = full; }
    }

    private final ArrayDeque<Job> queue = new ArrayDeque<Job>();
    private Job current;
    private boolean jobLoaded;
    private final Map<String, JSONObject> items = new LinkedHashMap<String, JSONObject>();
    private int tries;
    private boolean requested;
    private int pages;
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
        mode = ctx.getConfig("mode", "增量");
        logTargetCompatibility();
        hookNotify();
        lastAct = ctx.getConfig("_scan_done", "0");
        lastFetchAct = ctx.getConfig("_fetch_seen", "0");
        ctx.log("mode=" + mode);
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
                    mode = ctx.getConfig("mode", mode);
                    String act = ctx.getConfig("_act_scan", "0");
                    if (act != null && !act.equals(lastAct)) {
                        lastAct = act;
                        ctx.setConfig("_scan_done", act);
                        ctx.log("manual scan requested mode=" + mode);
                        enqueue("", "全量".equals(mode));
                    }
                    String fa = ctx.getConfig("_act_fetch_uin", "0");
                    if (fa != null && !fa.equals(lastFetchAct)) {
                        lastFetchAct = fa;
                        ctx.setConfig("_fetch_seen", fa);
                        String tu = ctx.getConfig("_act_target_uin", "");
                        if (tu != null && tu.matches("\\d{5,12}")) {
                            ctx.log("target fetch requested uin=" + tu);
                            enqueue(tu, true);
                        }
                    }
                } catch (Throwable t) {
                    ctx.log("poll scan cmd error: " + t);
                }
                poller.postDelayed(this, 1200L);
            }
        }, 1200L);
    }

    // ------------------------------------------------------------ hook

    private void hookNotify() {
        try {
            ctx.hookMethod("com.tencent.mobileqq.app.BusinessHandler", "notifyUI",
                    new Class<?>[]{int.class, boolean.class, Object.class},
                    new PluginContext.HookCallback() {
                        @Override public boolean before(Object[] args) { return false; }

                        @Override public void after(Object[] args, Object result) {
                            try {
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

    private synchronized void enqueue(String uin, boolean full) {
        if ((uin == null || uin.isEmpty()) && !selfUin.isEmpty()) uin = selfUin;
        if (current != null && current.uin.equals(uin)) return;
        for (Job j : queue) {
            if (j.uin.equals(uin)) return;
        }
        queue.add(new Job(uin, full));
        pumpLocked();
    }

    private synchronized void pumpLocked() {
        if (current != null || queue.isEmpty()) return;
        current = queue.poll();
        jobLoaded = false;
        items.clear();
        tries = 0;
        requested = false;
        pages = 0;
        endTime = Integer.MAX_VALUE;
        main.postDelayed(new Runnable() {
            @Override public void run() { tryFetch(); }
        }, Math.max(300L, notBefore - System.currentTimeMillis()));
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
                if (current.uin.isEmpty()) current.uin = u;
            }
            String uin = current.uin;
            if (!jobLoaded) {
                loadStoreFor(uin);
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
                            tryFetch();
                        }
                    }
                }
            }, 15000L);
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
        main.postDelayed(new Runnable() {
            @Override public void run() { tryFetch(); }
        }, RETRY_MS);
    }

    private synchronized void abortJob(String why) {
        ctx.log("fetch abort (" + why + ") uin=" + (current == null ? "?" : current.uin));
        current = null;
        requested = false;
        jobLoaded = false;
        pumpLocked();
    }

    // ------------------------------------------------------------ response

    private synchronized void onHistoryRsp(Object rsp) {
        if (current == null || !requested) {
            ctx.log("rsp with no active job, ignore");
            return;
        }
        try {
            requested = false;
            tries = 0;
            int ret = toInt(readField(rsp, "resultFieldNumber"));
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

                    String key = feedsId.isEmpty() ? text : feedsId;
                    JSONObject old = items.get(key);
                    if (old == null) added++;
                    else if (old.optInt("v", 0) < 2) needRefresh++;
                    items.put(key, o);
                }
            }
            saveStore(current.uin);
            ctx.log("history rsp uin=" + current.uin + " ret=" + ret + " over=" + over
                    + " got=" + got + " total=" + items.size() + " added=" + added
                    + " needRefresh=" + needRefresh);

            boolean stop = over || got <= 0;
            if (!stop && !current.full && added == 0 && needRefresh == 0) {
                ctx.log("增量: 整页均已存在，停止");
                stop = true;
            }
            if (!stop && pages < MAX_PAGES && minTime != Long.MAX_VALUE) {
                pages++;
                endTime = minTime - 1;
                requested = false;
                main.postDelayed(new Runnable() {
                    @Override public void run() { tryFetch(); }
                }, 800L);
            } else {
                ctx.log("history fetch done, uin=" + current.uin
                        + " pages=" + pages + " total=" + items.size());
                ctx.setConfig("_last_fetch", current.uin + ":" + items.size()
                        + ":" + System.currentTimeMillis());
                current = null;
                requested = false;
                jobLoaded = false;
                pumpLocked();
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

    private void loadStoreFor(String uin) throws Exception {
            File f = perUinFile(uin);
            if (!f.exists() && !selfUin.isEmpty() && uin.equals(selfUin)) f = legacyFile();
            if (!f.exists()) return;
            byte[] buf = new byte[(int) f.length()];
            try (java.io.DataInputStream in = new java.io.DataInputStream(new FileInputStream(f))) {
                in.readFully(buf);
            }
            JSONObject root = new JSONObject(new String(buf, StandardCharsets.UTF_8));
            JSONArray arr = root.optJSONArray("items");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String key = o.optString("feedsId", "");
                    if (key.isEmpty()) key = o.optString("text", "");
                    if (key.isEmpty()) continue;
                    items.put(key, o);
                }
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

            ctx.putData("signature_history_" + uin, text);
            if (isSelf) ctx.putData("signature_history", text);
            ctx.log("saved uin=" + uin + " " + items.size() + " items"
                    + (isSelf ? " (self)" : ""));
        } catch (Throwable t) {
            ctx.log("save store error: " + t);
        }
    }

    private static void writeFile(File f, String text) {
        try {
            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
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