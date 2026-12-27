package com.operit.qqxposed.plugin.autosignin;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import com.operit.qqxposed.api.PluginContext;
import com.operit.qqxposed.api.QqPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 自动签到（QQ 群打卡）。
 *
 * 协议（QQ 9.3.95 反编译确认）：
 *   OidbSvc.0xeb7（service_type 1）
 *   写签到：oidb_0xeb7.ReqBody{ signInWriteReq = StSignInWriteReq{groupId, uid, clientVersion} }
 *   查状态：oidb_0xeb7.ReqBody{ signInStatusReq = StSignInStatusReq{groupId, uid, scene, clientVersion} }
 *   QQ 已有现成入口：
 *     com.tencent.mobileqq.troop.clockin.handler.TroopClockInHandler
 *       Q2(String groupId, String uid, int scene, boolean isWrite)  ← 私有，读写都走它
 *       N2(String groupId, String uid, int scene)                   ← isWrite=false（查）
 *       y0(String groupId, String uid)                              ← isWrite=true, scene=0（签到）
 *   回包：onReceive → parseOIDBPkg → notifyUI(type, ok, Object[]{troopUin, memberUin, StSignInWriteRsp})
 *     type == com.tencent.mobileqq.troop.clockin.api.b.d == 1
 *     StSignInWriteRsp.ret.code / ret.msg 是结果码与文案
 *
 * 群列表：com.tencent.qqnt.troop.ITroopListRepoApi#getTroopListFromCache() → List<TroopInfo>
 *   （QRoute.api(ITroopListRepoApi.class) 或 appRuntime.getRuntimeService(...) 取实例）
 *
 * 交互（面板 qxw-panel.json，API v3 的 checklist 控件）：
 *   - 开关 enabled：每天自动跑一次（同一个自然日只跑一次）
 *   - options mode：whitelist（默认）/ blacklist
 *   - checklist key=selected：面板里逐条勾选群聊，壳把勾选集写回 prefs selected（换行分隔）
 *   - button refresh：重新读群列表（结果写 data auto_signin_groups，面板 checklist 自动重画）
 *   - button sign_now：立刻跑一次；data auto_signin_log：签到记录
 */
public final class AutoSigninPlugin implements QqPlugin {

    public static final String ID = "auto-signin";

    private static final String PROCESS_MAIN = "com.tencent.mobileqq";
    private static final String CLOCK_HANDLER =
            "com.tencent.mobileqq.troop.clockin.handler.TroopClockInHandler";
    private static final String TROOP_REPO_API = "com.tencent.qqnt.troop.ITroopListRepoApi";
    /** com.tencent.mobileqq.troop.clockin.api.b.d == 1（写签到回包的 notifyUI type） */
    private static final int NOTIFY_TYPE_SIGN = 1;
    private static final long RESPONSE_TIMEOUT_MS = 12000L;
    private static final long SEND_GAP_MS = 1800L;
    private static final int MAX_GROUPS = 300;
    private static final long AUTO_CHECK_MS = 15000L;

    private PluginContext ctx;
    private ClassLoader cl;

    private Handler main;
    private Handler poller;
    private Handler pub;
    private ExecutorService worker;

    // ---- 命令通道：上次已处理的 _act_* 时间戳 ----
    private String lastRefreshAct = "0";
    private String lastSignAct = "0";

    private long lastAutoCheck = 0L;

    // ---- 群列表缓存 [0]=uin [1]=name ----
    private final Object groupsLock = new Object();
    private final List<String[]> groups = new ArrayList<String[]>();

    // ---- 签到响应（hook 写入，worker 等待） ----
    private final Object rspLock = new Object();
    private String awaitingUin = null;
    private boolean rspArrived = false;
    private int rspCode = -1;
    private String rspMsg = "";

    // ---- 是否正在签到 ----
    private final Object signLock = new Object();
    private boolean signing = false;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onLoad(PluginContext ctx) {
        this.ctx = ctx;
        this.cl = ctx.hostClassLoader();
        if (!PROCESS_MAIN.equals(ctx.processName())) return;

        main = new Handler(Looper.getMainLooper());
        HandlerThread pt = new HandlerThread("qxw-autosign-poll");
        pt.start();
        poller = new Handler(pt.getLooper());
        HandlerThread pt2 = new HandlerThread("qxw-autosign-pub");
        pt2.start();
        pub = new Handler(pt2.getLooper());

        ThreadFactory tf = new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "qxw-autosign-worker");
                t.setDaemon(true);
                return t;
            }
        };
        worker = Executors.newSingleThreadExecutor(tf);

        // 恢复命令通道的已处理游标
        lastRefreshAct = ctx.getConfig("_refresh_seen", "0");
        lastSignAct = ctx.getConfig("_sign_seen", "0");

        hookNotify();
        startCommandPoll();
        ctx.log("auto-signin loaded");
    }

    // ------------------------------------------------------------------ hook

    /** 监听 TroopClockInHandler 的 notifyUI，抓签到回包。 */
    private void hookNotify() {
        try {
            ctx.hook("com.tencent.mobileqq.app.BusinessHandler", "notifyUI",
                    new Class<?>[]{int.class, boolean.class, Object.class},
                    new PluginContext.Hook() {
                        @Override public void after(PluginContext.HookParam p) {
                            try {
                                handleNotify(p.args());
                            } catch (Throwable t) {
                                ctx.log("notify hook err: " + t);
                            }
                        }
                    });
            ctx.log("hooked notifyUI");
        } catch (Throwable t) {
            ctx.log("hook notifyUI failed: " + t);
        }
    }

    private void handleNotify(Object[] args) {
        if (args == null || args.length < 3) return;
        Object t0 = args[0];
        if (!(t0 instanceof Integer) || ((Integer) t0).intValue() != NOTIFY_TYPE_SIGN) return;
        Object data = args[2];
        if (!(data instanceof Object[])) return;
        Object[] a = (Object[]) data;
        if (a.length < 3) return;
        if (!(a[0] instanceof String)) return;
        String troop = (String) a[0];
        Object rsp = a[2];
        if (rsp == null) return;
        String cn = rsp.getClass().getSimpleName();
        if (cn == null || !cn.contains("StSignInWriteRsp")) return;

        int code = -1;
        String msg = "";
        try {
            Object ret = readField(rsp, "ret");
            if (ret != null) {
                Object codeField = readField(ret, "code");
                Object cv = invokeNoArg(codeField, "get");
                if (cv instanceof Number) code = ((Number) cv).intValue();
                Object msgField = readField(ret, "msg");
                Object mv = invokeNoArg(msgField, "get");
                if (mv != null) msg = String.valueOf(mv);
            }
        } catch (Throwable t) {
            ctx.log("parse clockin rsp err: " + t);
        }

        boolean matched = false;
        synchronized (rspLock) {
            if (awaitingUin != null && awaitingUin.equals(troop)) {
                rspArrived = true;
                rspCode = code;
                rspMsg = msg == null ? "" : msg;
                rspLock.notifyAll();
                matched = true;
            }
        }
        if (!matched) {
            ctx.log("clockin notify ignored troop=" + troop + " code=" + code);
        }
    }

    // ------------------------------------------------------------- command poll

    private void startCommandPoll() {
        poller.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    pollOnce();
                } catch (Throwable t) {
                    ctx.log("poll err: " + t);
                }
                poller.postDelayed(this, 400L);
            }
        }, 400L);
    }

    private void pollOnce() {
        String act = ctx.getConfig("_act_refresh", "0");
        if (act != null && !act.equals(lastRefreshAct)) {
            lastRefreshAct = act;
            ctx.setConfig("_refresh_seen", act);
            ctx.log("cmd refresh groups");
            refreshGroups();
        }
        act = ctx.getConfig("_act_sign_now", "0");
        if (act != null && !act.equals(lastSignAct)) {
            lastSignAct = act;
            ctx.setConfig("_sign_seen", act);
            ctx.log("cmd sign now");
            manualSign();
        }

        long now = System.currentTimeMillis();
        if (now - lastAutoCheck >= AUTO_CHECK_MS) {
            lastAutoCheck = now;
            tickAuto();
        }
    }

    /** 每天自动跑一次。 */
    private void tickAuto() {
        try {
            if (!"true".equals(ctx.getConfig("enabled", "true"))) return;
            String today = todayStr();
            if (today.equals(ctx.getConfig("_last_auto_date", ""))) return;
            List<String> targets = computeTargets();
            if (targets.isEmpty()) {
                ctx.log("auto: no targets");
                return;
            }
            ctx.setConfig("_last_auto_date", today);
            ctx.log("auto: sign " + targets.size() + " groups");
            startSign(targets, "auto");
        } catch (Throwable t) {
            ctx.log("tickAuto err: " + t);
        }
    }

    private void manualSign() {
        List<String> targets = computeTargets();
        if (targets.isEmpty()) {
            ctx.log("manual: no targets");
            return;
        }
        ctx.log("manual: sign " + targets.size() + " groups");
        startSign(targets, "manual");
    }

    private boolean groupsEmpty() {
        synchronized (groupsLock) {
            return groups.isEmpty();
        }
    }

    private List<String> groupUins() {
        List<String> out = new ArrayList<String>();
        synchronized (groupsLock) {
            for (String[] g : groups) out.add(g[0]);
        }
        return out;
    }

    private List<String> computeTargets() {
        List<String> sel = parseList(ctx.getConfig("selected", ""));
        String mode = ctx.getConfig("mode", "whitelist");
        if ("blacklist".equals(mode)) {
            if (groupsEmpty()) refreshGroups();
            List<String> all = groupUins();
            Set<String> selSet = new HashSet<String>(sel);
            List<String> out = new ArrayList<String>();
            for (String g : all) {
                if (!selSet.contains(g)) out.add(g);
            }
            return out;
        }
        // whitelist：只签到已选群
        return sel;
    }

    private static List<String> parseList(String s) {
        List<String> out = new ArrayList<String>();
        if (s == null) return out;
        for (String p : s.split("[\\s,，;；]+")) {
            String t = p.trim();
            if (t.matches("\\d{5,12}") && !out.contains(t)) out.add(t);
        }
        return out;
    }

    // --------------------------------------------------------------- group list

    private void refreshGroups() {
        List<String[]> q = queryGroupList(true);
        if (q != null && !q.isEmpty()) {
            applyGroups(q);
            return;
        }
        Object api = repoApi();
        if (api == null) {
            ctx.log("refresh: repo api null");
            return;
        }
        // 群列表缓存未初始化（后台启动时常见）→ 调 preloadTroopList 触发拉取，然后轮询等缓存
        boolean kicked = false;
        try {
            kicked = invokeNoArg(api, "preloadTroopList") != null
                    || kickVoid(api, "preloadTroopList");
        } catch (Throwable t) {
            ctx.log("preloadTroopList err: " + t);
        }
        ctx.log("refresh: cache empty, preload=" + kicked
                + " myUin=" + callString(appRuntime(), "getCurrentAccountUin"));
        boolean kernelKick = kickKernelGroupList();
        ctx.log("refresh: kernel getGroupList kick=" + kernelKick);
        waitAndRefresh(1);
    }

    private static final java.lang.reflect.InvocationHandler EMPTY_HANDLER =
            new java.lang.reflect.InvocationHandler() {
                @Override public Object invoke(Object proxy, Method method, Object[] args) {
                    return null;
                }
            };

    /** 兜底：IKernelService.getGroupService().getGroupList(true, cb)。 */
    private boolean kickKernelGroupList() {
        try {
            Object app = appRuntime();
            if (app == null) return false;
            Class<?> iks = Class.forName("com.tencent.qqnt.kernel.api.IKernelService", false, cl);
            Method grs = findMethod(app.getClass(), "getRuntimeService", 2);
            if (grs == null) return false;
            grs.setAccessible(true);
            Object kernel = grs.invoke(app, iks, "");
            if (kernel == null) return false;
            Object groupService = invokeNoArg(kernel, "getGroupService");
            if (groupService == null) {
                ctx.log("kickKernel: getGroupService null");
                return false;
            }
            Class<?> cbIface = Class.forName(
                    "com.tencent.qqnt.kernel.nativeinterface.IOperateCallback", false, cl);
            ClassLoader cbl = cbIface.getClassLoader() != null ? cbIface.getClassLoader() : cl;
            Object cb = java.lang.reflect.Proxy.newProxyInstance(
                    cbl, new Class<?>[]{cbIface},
                    new java.lang.reflect.InvocationHandler() {
                        @Override public Object invoke(Object proxy, Method method, Object[] args) {
                            try {
                                if ("onResult".equals(method.getName())) {
                                    int code = args != null && args.length > 0
                                            && args[0] instanceof Number
                                            ? ((Number) args[0]).intValue() : -1;
                                    String msg = args != null && args.length > 1
                                            ? String.valueOf(args[1]) : "";
                                    ctx.log("kernel getGroupList onResult code=" + code + " " + msg);
                                }
                            } catch (Throwable ignored) {
                            }
                            return null;
                        }
                    });
            Method gl = findMethod(groupService.getClass(), "getGroupList", 2);
            if (gl == null) {
                ctx.log("kickKernel: getGroupList not found");
                return false;
            }
            gl.setAccessible(true);
            gl.invoke(groupService, Boolean.TRUE, cb);
            return true;
        } catch (Throwable t) {
            ctx.log("kickKernelGroupList err: " + t);
            return false;
        }
    }

    private static boolean kickVoid(Object o, String name) {
        try {
            for (Method m : o.getClass().getMethods()) {
                if (m.getName().equals(name) && m.getParameterTypes().length == 0) {
                    m.setAccessible(true);
                    m.invoke(o);
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private void waitAndRefresh(final int attempt) {
        if (attempt > 15) {
            ctx.log("refresh: still empty after " + attempt + " tries");
            return;
        }
        poller.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    List<String[]> q = queryGroupList(false);
                    if (q != null && !q.isEmpty()) {
                        applyGroups(q);
                        ctx.log("refresh: got " + q.size() + " groups after " + attempt + "s");
                    } else {
                        waitAndRefresh(attempt + 1);
                    }
                } catch (Throwable t) {
                    ctx.log("waitAndRefresh err: " + t);
                    waitAndRefresh(attempt + 1);
                }
            }
        }, 1000L);
    }

    private void applyGroups(List<String[]> q) {
        synchronized (groupsLock) {
            groups.clear();
            groups.addAll(q);
        }
        publishGroups();
        ctx.log("refresh groups: " + q.size());
    }

    private volatile Object repoApi;

    private Object repoApi() {
        if (repoApi != null) return repoApi;
        try {
            Object app = appRuntime();
            if (app == null) return null;
            Class<?> apiCls = Class.forName(TROOP_REPO_API, false, cl);
            Object api = null;
            try {
                Class<?> qr = Class.forName("com.tencent.mobileqq.qroute.QRoute", false, cl);
                Method m = findMethod(qr, "api", 1);
                if (m != null) {
                    m.setAccessible(true);
                    api = m.invoke(null, apiCls);
                }
            } catch (Throwable t) {
                ctx.log("QRoute.api err: " + t);
            }
            if (api == null) {
                try {
                    Method m = findMethod(app.getClass(), "getRuntimeService", 2);
                    if (m != null) {
                        m.setAccessible(true);
                        api = m.invoke(app, apiCls, "");
                    }
                } catch (Throwable t) {
                    Throwable c = t.getCause() != null ? t.getCause() : t;
                    ctx.log("getRuntimeService err: " + c);
                }
            }
            if (api != null) repoApi = api;
            return api;
        } catch (Throwable t) {
            ctx.log("repoApi err: " + t);
            return null;
        }
    }

    /** ITroopListRepoApi#getTroopListFromCache() → List<TroopInfo>。 */
    private List<String[]> queryGroupList(boolean verbose) {
        try {
            Object api = repoApi();
            if (api == null) {
                if (verbose) ctx.log("queryGroup: repo api null");
                return null;
            }
            if (verbose) {
                ctx.log("repo api=" + api.getClass().getName()
                        + " inited=" + invokeNoArg(api, "isTroopListInited"));
            }
            Object list = invokeNoArg(api, "getTroopListFromCache");
            if (!(list instanceof List)) {
                if (verbose) ctx.log("queryGroup: cache not a list: " + list);
                return null;
            }
            List<String[]> out = new ArrayList<String[]>();
            for (Object it : (List<?>) list) {
                if (it == null) continue;
                String uin = firstNonEmpty(fieldString(it, "troopuin"),
                        callString(it, "getTroopUIN"), callString(it, "getTroopUin"),
                        fieldString(it, "groupCode"));
                if (uin == null) continue;
                String name = firstNonEmpty(fieldString(it, "troopname"),
                        callString(it, "getTroopName"), fieldString(it, "groupName"));
                out.add(new String[]{uin, name == null ? "" : name});
            }
            if (verbose) ctx.log("getTroopListFromCache -> " + out.size());
            return out;
        } catch (Throwable t) {
            ctx.log("queryGroupList err: " + t);
            return null;
        }
    }

    private void publishGroups() {
        try {
            List<String[]> snapshot;
            synchronized (groupsLock) {
                snapshot = new ArrayList<String[]>(groups);
            }
            Collections.sort(snapshot, new Comparator<String[]>() {
                @Override public int compare(String[] a, String[] b) {
                    int c = a[1].compareTo(b[1]);
                    return c != 0 ? c : a[0].compareTo(b[0]);
                }
            });
            Set<String> sel = new HashSet<String>(parseList(ctx.getConfig("selected", "")));
            JSONArray arr = new JSONArray();
            for (String[] g : snapshot) {
                JSONObject o = new JSONObject();
                o.put("title", g[1].isEmpty() ? g[0] : g[1] + " (" + g[0] + ")");
                o.put("sub", sel.contains(g[0]) ? "已选" : "未选");
                o.put("uin", g[0]);
                arr.put(o);
            }
            JSONObject root = new JSONObject();
            root.put("updatedAt", System.currentTimeMillis());
            root.put("count", arr.length());
            root.put("items", arr);
            putDataSafe("auto_signin_groups", root.toString());
        } catch (Throwable t) {
            ctx.log("publishGroups err: " + t);
        }
    }

    // ------------------------------------------------------------------ sign-in

    private void startSign(final List<String> targets, final String source) {
        synchronized (signLock) {
            if (signing) {
                ctx.log("sign already running, skip (" + source + ")");
                return;
            }
            signing = true;
        }
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    doSign(targets, source);
                } catch (Throwable t) {
                    ctx.log("doSign err: " + t);
                } finally {
                    synchronized (signLock) {
                        signing = false;
                    }
                }
            }
        });
    }

    private void doSign(List<String> targets, String source) {
        Object app = appRuntime();
        if (app == null) {
            ctx.log("sign: appRuntime null");
            return;
        }
        Object handler = clockHandler(app);
        if (handler == null) {
            ctx.log("sign: clock handler null");
            return;
        }
        String myUin = callString(app, "getCurrentAccountUin");
        if (myUin == null || myUin.isEmpty() || "0".equals(myUin)) {
            ctx.log("sign: my uin unavailable");
            return;
        }

        JSONArray rows = new JSONArray();
        int ok = 0, fail = 0;
        int limit = Math.min(targets.size(), MAX_GROUPS);
        for (int i = 0; i < limit; i++) {
            String g = targets.get(i);
            if (g == null || !g.matches("\\d{5,12}")) continue;
            boolean arrived = signOne(handler, g, myUin);
            if (!arrived) {
                try { Thread.sleep(500L); } catch (InterruptedException ignored) { break; }
                arrived = signOne(handler, g, myUin);
            }
            int code;
            String msg;
            synchronized (rspLock) {
                code = rspCode;
                msg = rspMsg;
            }
            String sub;
            if (!arrived) {
                sub = "超时";
                fail++;
            } else if (code == 0) {
                sub = "成功";
                ok++;
            } else {
                sub = "失败(" + code + ")" + (msg == null || msg.isEmpty() ? "" : " " + msg);
                fail++;
            }
            try {
                JSONObject row = new JSONObject();
                row.put("title", groupLabel(g));
                row.put("sub", sub);
                row.put("time", System.currentTimeMillis());
                rows.put(row);
            } catch (Throwable ignored) {
            }
            ctx.log("sign " + g + " -> " + sub);
            publishLog(rows);
            if (i + 1 < limit) {
                try { Thread.sleep(SEND_GAP_MS); } catch (InterruptedException ignored) { break; }
            }
        }
        publishLog(rows);
        ctx.log("sign done(" + source + ") ok=" + ok + " fail=" + fail);
    }

    /** 发一次 y0(groupUin, myUin) 并等 notifyUI 回包。 */
    private boolean signOne(Object handler, String uin, String myUin) {
        synchronized (rspLock) {
            awaitingUin = uin;
            rspArrived = false;
            rspCode = -1;
            rspMsg = "";
        }
        boolean sent = invokeY0(handler, uin, myUin);
        if (!sent) {
            synchronized (rspLock) { awaitingUin = null; }
            return false;
        }
        long deadline = System.currentTimeMillis() + RESPONSE_TIMEOUT_MS;
        synchronized (rspLock) {
            while (!rspArrived) {
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0) break;
                try {
                    rspLock.wait(Math.min(rem, 1000L));
                } catch (InterruptedException ignored) {
                    break;
                }
            }
            awaitingUin = null;
            return rspArrived;
        }
    }

    private boolean invokeY0(Object handler, String uin, String myUin) {
        try {
            Method m = handler.getClass().getMethod("y0", String.class, String.class);
            m.setAccessible(true);
            m.invoke(handler, uin, myUin);
            return true;
        } catch (Throwable t) {
            ctx.log("invoke y0 err: " + t);
            return false;
        }
    }

    private Object clockHandler(Object app) {
        try {
            Method m = findMethod(app.getClass(), "getBusinessHandler", 1);
            if (m == null) return null;
            m.setAccessible(true);
            return m.invoke(app, CLOCK_HANDLER);
        } catch (Throwable t) {
            ctx.log("getBusinessHandler err: " + t);
            return null;
        }
    }

    private String groupLabel(String uin) {
        synchronized (groupsLock) {
            for (String[] g : groups) {
                if (g[0].equals(uin)) {
                    return g[1].isEmpty() ? uin : g[1] + " (" + uin + ")";
                }
            }
        }
        return uin;
    }

    private void publishLog(JSONArray rows) {
        try {
            JSONObject root = new JSONObject();
            root.put("updatedAt", System.currentTimeMillis());
            root.put("count", rows.length());
            root.put("items", rows);
            putDataSafe("auto_signin_log", root.toString());
        } catch (Throwable t) {
            ctx.log("publishLog err: " + t);
        }
    }

    // ------------------------------------------------------------------- utils

    private Object appRuntime() {
        try {
            Class<?> mq = Class.forName("mqq.app.MobileQQ", false, cl);
            Field sf = mq.getDeclaredField("sMobileQQ");
            sf.setAccessible(true);
            Object mobileQQ = sf.get(null);
            if (mobileQQ == null) return null;
            try {
                Object rt = mobileQQ.getClass().getMethod("peekAppRuntime").invoke(mobileQQ);
                if (rt != null) return rt;
            } catch (Throwable ignored) {}
            Field f = mq.getDeclaredField("mAppRuntime");
            f.setAccessible(true);
            return f.get(mobileQQ);
        } catch (Throwable t) {
            return null;
        }
    }

    private void putDataSafe(final String key, final String value) {
        if (pub != null) {
            pub.post(new Runnable() {
                @Override public void run() {
                    try { ctx.putData(key, value); } catch (Throwable ignored) {}
                }
            });
        } else {
            try { ctx.putData(key, value); } catch (Throwable ignored) {}
        }
    }

    private static String todayStr() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    private static Object readField(Object o, String name) {
        if (o == null) return null;
        Class<?> c = o.getClass();
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (Throwable ignored) {
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static String fieldString(Object o, String name) {
        Object v = readField(o, name);
        return v == null ? null : String.valueOf(v);
    }

    private static String callString(Object o, String name) {
        Object v = invokeNoArg(o, name);
        return v == null ? null : String.valueOf(v);
    }

    private static Object invokeNoArg(Object o, String name) {
        if (o == null) return null;
        Class<?> c = o.getClass();
        while (c != null && c != Object.class) {
            try {
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getName().equals(name) && m.getParameterTypes().length == 0) {
                        m.setAccessible(true);
                        return m.invoke(o);
                    }
                }
            } catch (Throwable ignored) {
            }
            c = c.getSuperclass();
        }
        try {
            for (Method m : o.getClass().getMethods()) {
                if (m.getName().equals(name) && m.getParameterTypes().length == 0) {
                    m.setAccessible(true);
                    return m.invoke(o);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Method findMethod(Class<?> k, String name, int paramCount) {
        Class<?> c = k;
        while (c != null && c != Object.class) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterTypes().length == paramCount) {
                    return m;
                }
            }
            c = c.getSuperclass();
        }
        try {
            for (Method m : k.getMethods()) {
                if (m.getName().equals(name) && m.getParameterTypes().length == paramCount) {
                    return m;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isEmpty() && !"0".equals(v)) return v;
        }
        return null;
    }
}
