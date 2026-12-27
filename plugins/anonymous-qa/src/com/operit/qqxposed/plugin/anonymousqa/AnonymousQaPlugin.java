package com.operit.qqxposed.plugin.anonymousqa;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import com.operit.qqxposed.api.PluginContext;
import com.operit.qqxposed.api.QqPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 匿问我答下载（QQ 9.3.95）。
 *
 * 资料卡 SummaryCard 的 businessType=19 只是「资料卡预览」：只回 5 条、str_ans 被截断成 "...."、
 * cookie 恒空、is_fetch_over=true → 永远翻不了页。所以列表改走原始 OIDB：
 *
 *   OidbSvc.0xec4_1   ReqBody{ uint64_uin, uint64_quest_num(1..10), uint64_comment_num,
 *                              bytes_cookie, uint32_fetch_type }
 *                     RspBody{ msg_quest[], bool_is_fetch_over, uint32_total_quest_num,
 *                              bytes_cookie("basetime=..&hasFinish=0/1&pageFeeds=.."),
 *                              uint32_ret, uint32_answered_quest_num }
 *     翻页：上一页响应的 bytes_cookie 原样回灌 ReqBody.bytes_cookie；hasFinish=1 或 cookie 空 → 停。
 *     字段号走 QQ 自己的 pb 类（按字段名 set，不写死号码）。
 *
 *   OidbSvc.0xecf_1   详情（完整回答）：ReqBody{ uint64_uin, uint64_comment_num,
 *                              uint64_quest_time, str_quest_id } → RspBody.msg_quest.str_ans
 *
 * 发送：ToServiceMsg("mobileqq.service", uin, "OidbSvc.xxx") → putWupBuffer(oidb 信封)
 *       → AppInterface.sendToService(msg)
 * 回包：hook mqq.app.msghandle.MsgRespHandler.dispatchRespMsg → MsfMessagePair.fromServiceMsg
 * oidb 信封：请求 f1=cmd f2=sub f4=body；响应 f3=ErrorCode f4=body f5=ErrorInfo
 */
public class AnonymousQaPlugin implements QqPlugin {

    private static final String PROCESS_MAIN = "com.tencent.mobileqq";

    private static final int CMD_EC4 = 0xec4;
    private static final int CMD_ECF = 0xecf;
    private static final int SUB = 1;
    private static final String SVC_EC4 = "OidbSvc.0xec4_1";
    private static final String SVC_ECF = "OidbSvc.0xecf_1";

    private static final String REQ_EC4 = "tencent.im.oidb.cmd0xec4.oidb_0xec4$ReqBody";
    private static final String RSP_EC4 = "tencent.im.oidb.cmd0xec4.oidb_0xec4$RspBody";
    private static final String REQ_ECF = "tencent.im.oidb.cmd0xecf.oidb_0xecf$ReqBody";
    private static final String RSP_ECF = "tencent.im.oidb.cmd0xecf.oidb_0xecf$RspBody";
    private static final String TSMSG = "com.tencent.qphone.base.remote.ToServiceMsg";
    private static final String BMI = "com.tencent.mobileqq.pb.ByteStringMicro";
    private static final String RESP_HANDLER = "mqq.app.msghandle.MsgRespHandler";

    private static final int PAGE_SIZE = 10;      // 实测 1..10，>10 服务端返空
    private static final int MAX_PAGES = 500;
    private static final int MAX_DETAILS = 5000;
    private static final long TIMEOUT_MS = 15000L;
    private static final int MAX_TRIES = 6;
    private static final int MAX_STAGNANT_PAGES = 5;
    private static final long LIST_GAP_MS = 550L;
    private static final long DETAIL_GAP_MS = 330L;
    private static final int DETAIL_COMMENT_NUM = 20;

    private static final String PHASE_IDLE = "";
    private static final String PHASE_LIST = "list";
    private static final String PHASE_DETAIL = "detail";

    private PluginContext ctx;
    private Handler main;
    private Handler poller;
    private Handler pub;

    private String lastDumpAct = "0";
    private String lastFetchAct = "0";
    private String lastBatchAct = "0";
    private String lastStopAct = "0";

    private final ArrayDeque<String> queue = new ArrayDeque<String>();
    private volatile String currentUin;

    private String phase = PHASE_IDLE;
    private long reqSeq;
    private int tries;
    private volatile boolean waiting;
    private volatile int pendingCmd;

    private int pageNo;
    private int stagnantPages;
    private byte[] pageCookie;
    private boolean hasMore;
    private final LinkedHashMap<String, JSONObject> items = new LinkedHashMap<String, JSONObject>();
    private String curNick = "";
    private int curTotal;
    private int curAnswered;
    private int curRet;
    private boolean curOver;

    private final List<JSONObject> detailQueue = new ArrayList<JSONObject>();
    private int detailIdx;
    private String pendingDetailId = "";

    private String selfUin = "";

    // 缓存反射对象（dispatch 钩子很热）
    private static volatile Field pairFromField;
    private static volatile Method fromGetCmd;
    private static volatile Method fromGetWup;
    private static volatile Method sendToServiceMethod;
    private static int dispatchSeen;

    @Override
    public String id() {
        return "anonymous-qa";
    }

    @Override
    public void onLoad(PluginContext ctx) {
        this.ctx = ctx;
        if (!PROCESS_MAIN.equals(ctx.processName())) return;

        main = new Handler(Looper.getMainLooper());
        HandlerThread t1 = new HandlerThread("qxw-anon-poll");
        t1.start();
        poller = new Handler(t1.getLooper());
        HandlerThread t2 = new HandlerThread("qxw-anon-pub");
        t2.start();
        pub = new Handler(t2.getLooper());

        lastDumpAct = ctx.getConfig("_dump_seen", "0");
        lastFetchAct = ctx.getConfig("_fetch_seen", "0");
        lastBatchAct = ctx.getConfig("_batch_seen", "0");
        lastStopAct = ctx.getConfig("_stop_seen", "0");
        ctx.setConfig("_progress", "");
        ctx.setConfig("_queue", "");

        startPoll();
        ctx.log("anonymous-qa loaded (oidb 0xec4_1 paging via IOidbApi)");
    }

    private void hookDispatch() {
        try {
            ctx.hookAllMethods(RESP_HANDLER, "dispatchRespMsg", new PluginContext.Hook() {
                @Override public void before(PluginContext.HookParam p) {
                    try { onDispatch(p.args()); }
                    catch (Throwable t) { ctx.log("onDispatch err: " + t); }
                }
            });
            ctx.log("hooked dispatchRespMsg");
        } catch (Throwable t) {
            ctx.log("hook dispatchRespMsg failed: " + t);
        }
    }

    // ------------------------------------------------------------ 回包入口

    /** dispatchRespMsg(MobileQQ, MsfMessagePair, MsfRespHandleUtil, MsfServiceSdk) */
    private void onDispatch(Object[] args) {
        if (args == null || args.length < 2) return;
        Object pair = args[1];
        if (pair == null) return;
        try {
            Field ff = pairFromField;
            if (ff == null) {
                ff = pair.getClass().getDeclaredField("fromServiceMsg");
                ff.setAccessible(true);
                pairFromField = ff;
            }
            Object from = ff.get(pair);
            if (from == null) return;

            Method gcmd = fromGetCmd;
            if (gcmd == null) {
                gcmd = from.getClass().getMethod("getServiceCmd");
                fromGetCmd = gcmd;
            }
            Object cmdo = gcmd.invoke(from);
            String cmd = cmdo == null ? "" : String.valueOf(cmdo);
            if (cmd == null) return;
            if (!SVC_EC4.equalsIgnoreCase(cmd) && !SVC_ECF.equalsIgnoreCase(cmd)) return;

            Method gw = fromGetWup;
            if (gw == null) {
                gw = from.getClass().getMethod("getWupBuffer");
                fromGetWup = gw;
            }
            Object wb = gw.invoke(from);
            if (!(wb instanceof byte[])) return;
            byte[] buf = (byte[]) wb;
            ctx.log("resp(dispatch, skip) " + cmd + " len=" + buf.length);
            // 回包统一走 IOidbApi.onResult（data 就是干净的 RspBody）；这里只记录不乱动状态
        } catch (Throwable t) {
            ctx.log("onDispatch err: " + t);
        }
    }

    // ------------------------------------------------------------ 列表（0xec4_1，cookie 翻页）

    private void handleEc4(byte[] buf) {
        byte[] body = extractOidbBody(buf, CMD_EC4);
        if (body == null) { ctx.log("ec4 no body"); return; }
        synchronized (this) {
            if (currentUin == null || !PHASE_LIST.equals(phase) || !waiting) return;
            waiting = false;
            boolean ok = parseEc4Locked(body);
            if (!ok) {
                retryCurrentLocked(reqSeq);
                return;
            }
            tries = 0;
            saveStoreLocked();
            postProgressLocked(items.size());
            if (hasMore && pageNo + 1 < MAX_PAGES) {
                pageNo++;
                main.postDelayed(new Runnable() {
                    @Override public void run() {
                        synchronized (AnonymousQaPlugin.this) {
                            if (currentUin == null || !PHASE_LIST.equals(phase)) return;
                            sendListPageLocked();
                        }
                    }
                }, LIST_GAP_MS);
            } else {
                finishListLocked();
            }
        }
    }

    private boolean parseEc4Locked(byte[] body) {
        try {
            Object rsp = newPb(RSP_EC4, body);
            curTotal = toInt(pbGet(rsp, "uint32_total_quest_num"), 0);
            curAnswered = toInt(pbGet(rsp, "uint32_answered_quest_num"), 0);
            curRet = toInt(pbGet(rsp, "uint32_ret"), 0);
            curOver = boolOf(pbGet(rsp, "bool_is_fetch_over"));
            if (curRet != 0) {
                ctx.log("ec4 ret=" + curRet + " page=" + pageNo + " (retry)");
                return false;
            }
            int got = 0;
            int added = 0;
            Object lv = pbGet(rsp, "msg_quest");
            if (lv instanceof List) {
                for (Object q : (List<?>) lv) {
                    if (items.size() >= 5000) break;
                    JSONObject o = questJson(q);
                    if (o == null) continue;
                    String id = o.optString("id", "");
                    if (id.isEmpty()) {
                        id = "t" + o.optLong("questTime", 0L) + "_" + o.optString("quest", "").hashCode();
                    }
                    if (!items.containsKey(id)) {
                        items.put(id, o);
                        added++;
                        postProgressLocked(items.size());
                    }
                    got++;
                }
            }
            stagnantPages = (added == 0) ? (stagnantPages + 1) : 0;
            byte[] ck = bytesOf(pbGet(rsp, "bytes_cookie"));
            String ckStr = ck == null ? "" : new String(ck, StandardCharsets.UTF_8);
            if (curNick == null || curNick.isEmpty()) {
                String n = nickFromRaw(body);
                if (n != null && !n.isEmpty()) curNick = n;
            }
            boolean sameCookie = ck != null && pageCookie != null && ck.length > 0 && Arrays.equals(ck, pageCookie);
            boolean finish = ck == null || ck.length == 0 || ckStr.contains("hasFinish=1")
                    || sameCookie || stagnantPages >= MAX_STAGNANT_PAGES;
            pageCookie = ck;
            hasMore = !finish;
            ctx.log("ec4 page=" + pageNo + " got=" + got + " items=" + items.size()
                    + " total=" + curTotal + " answered=" + curAnswered
                    + " ret=" + curRet + " over=" + curOver
                    + " cookieLen=" + (ck == null ? -1 : ck.length)
                    + " ck=" + abbrev(ckStr));
            return true;
        } catch (Throwable t) {
            ctx.log("parse ec4 err: " + t + " cause=" + t.getCause());
            return false;
        }
    }

    private void sendListPageLocked() {
        final String uin = currentUin;
        if (uin == null) return;
        final long seq = ++reqSeq;
        waiting = true;
        try {
            byte[] body = buildEc4Req(uin, pageCookie);
            sendOidb(SVC_EC4, CMD_EC4, body);
            scheduleTimeoutLocked(seq);
        } catch (Throwable t) {
            ctx.log("send ec4 err: " + t);
            waiting = false;
            onSendErrorLocked(seq);
        }
    }

    private byte[] buildEc4Req(String uin, byte[] cookie) throws Exception {
        Class<?> cls = ctx.findClass(REQ_EC4);
        Object req = cls.newInstance();
        setPbLong(req, "uint64_uin", toLong(uin));
        setPbLong(req, "uint64_quest_num", PAGE_SIZE);
        setPbInt(req, "uint32_fetch_type", 1);
        if (cookie != null && cookie.length > 0) setPbBytes(req, "bytes_cookie", cookie);
        return (byte[]) cls.getMethod("toByteArray").invoke(req);
    }

    // ------------------------------------------------------------ 详情（0xecf_1，拿完整回答）

    private void handleEcf(byte[] buf) {
        byte[] body = extractOidbBody(buf, CMD_ECF);
        if (body == null) return;
        synchronized (this) {
            if (currentUin == null || !PHASE_DETAIL.equals(phase) || !waiting) return;
            String wantId = pendingDetailId;
            String id = null;
            String ans = null;
            try {
                Object rsp = newPb(RSP_ECF, body);
                Object mq = pbGet(rsp, "msg_quest");
                Object q = mq;
                if (mq instanceof List) {
                    List<?> l = (List<?>) mq;
                    q = l.isEmpty() ? null : l.get(0);
                }
                if (q != null) {
                    id = strOf(pbGet(q, "str_id"));
                    ans = clean(strOf(pbGet(q, "str_ans")));
                }
            } catch (Throwable t) {
                ctx.log("parse ecf err: " + t);
            }
            if (id == null || !id.equals(wantId)) {
                ctx.log("ecf mismatch want=" + abbrev(wantId));
                return;   // 不是我们这条（例如 H5 详情页发的）→ 继续等
            }
            waiting = false;
            tries = 0;
            JSONObject o = items.get(id);
            if (o != null && ans != null && !ans.isEmpty()) {
                try {
                    o.put("answer", ans);
                    o.put("answerFull", ans);
                    String quest = o.optString("quest", "");
                    o.put("text", "问：" + quest + "\n答：" + (ans.isEmpty() ? "—" : ans));
                } catch (Throwable ignored) {}
            }
            ctx.log("detail ok id=" + abbrev(id) + " ansLen=" + (ans == null ? -1 : ans.length()));
            detailIdx++;
            saveStoreLocked();
            postProgressLocked(items.size());
            continueDetailLocked();
        }
    }

    private void finishListLocked() {
        phase = PHASE_DETAIL;
        tries = 0;
        detailQueue.clear();
        for (JSONObject o : items.values()) {
            String a = o.optString("answer", "").trim();
            if (a.endsWith("...") || a.endsWith("…")) detailQueue.add(o);
        }
        detailIdx = 0;
        ctx.log("list done uin=" + currentUin + " items=" + items.size()
                + " total=" + curTotal + " needDetail=" + detailQueue.size());
        saveStoreLocked();
        continueDetailLocked();
    }

    private void continueDetailLocked() {
        if (currentUin == null) return;
        if (detailIdx >= detailQueue.size() || detailIdx >= MAX_DETAILS) {
            finishUinLocked();
            return;
        }
        main.postDelayed(new Runnable() {
            @Override public void run() {
                synchronized (AnonymousQaPlugin.this) {
                    if (currentUin == null || !PHASE_DETAIL.equals(phase)) return;
                    sendDetailLocked();
                }
            }
        }, detailIdx == 0 ? 0L : DETAIL_GAP_MS);
    }

    private void sendDetailLocked() {
        if (currentUin == null || detailIdx >= detailQueue.size()) return;
        JSONObject o = detailQueue.get(detailIdx);
        String id = o.optString("id", "");
        long qt = o.optLong("questTime", 0L);
        pendingDetailId = id;
        final long seq = ++reqSeq;
        waiting = true;
        try {
            byte[] body = buildEcfReq(currentUin, qt, id);
            sendOidb(SVC_ECF, CMD_ECF, body);
            scheduleTimeoutLocked(seq);
        } catch (Throwable t) {
            ctx.log("send ecf err: " + t);
            waiting = false;
            onSendErrorLocked(seq);
        }
    }

    private byte[] buildEcfReq(String uin, long questTime, String questId) throws Exception {
        Class<?> cls = ctx.findClass(REQ_ECF);
        Object req = cls.newInstance();
        setPbLong(req, "uint64_uin", toLong(uin));
        setPbLong(req, "uint64_quest_time", questTime);
        setPbLong(req, "uint64_comment_num", DETAIL_COMMENT_NUM);
        setPbStr(req, "str_quest_id", questId);
        return (byte[]) cls.getMethod("toByteArray").invoke(req);
    }

    // ------------------------------------------------------------ 超时 / 失败

    private void scheduleTimeoutLocked(final long seq) {
        main.postDelayed(new Runnable() {
            @Override public void run() {
                synchronized (AnonymousQaPlugin.this) {
                    if (seq != reqSeq || !waiting) return;
                    waiting = false;
                    tries++;
                    ctx.log("timeout phase=" + phase + " uin=" + currentUin + " tries=" + tries);
                    if (tries >= MAX_TRIES) {
                        skipCurrentPhaseLocked();
                    } else if (PHASE_LIST.equals(phase)) {
                        sendListPageLocked();
                    } else if (PHASE_DETAIL.equals(phase)) {
                        sendDetailLocked();
                    }
                }
            }
        }, TIMEOUT_MS);
    }

    private void retryCurrentLocked(final long seq) {
        if (seq != reqSeq) return;
        tries++;
        ctx.log("retry phase=" + phase + " uin=" + currentUin + " tries=" + tries + "/" + MAX_TRIES);
        if (tries >= MAX_TRIES) {
            skipCurrentPhaseLocked();
            return;
        }
        final long retrySeq = ++reqSeq;
        long delay = Math.min(6000L, 1500L * tries);
        main.postDelayed(new Runnable() {
            @Override public void run() {
                synchronized (AnonymousQaPlugin.this) {
                    if (retrySeq != reqSeq || currentUin == null || waiting) return;
                    if (PHASE_LIST.equals(phase)) sendListPageLocked();
                    else if (PHASE_DETAIL.equals(phase)) sendDetailLocked();
                }
            }
        }, delay);
    }

    private void onSendErrorLocked(final long seq) {
        retryCurrentLocked(seq);
    }

    private void skipCurrentPhaseLocked() {
        if (PHASE_LIST.equals(phase)) {
            finishListLocked();
        } else if (PHASE_DETAIL.equals(phase)) {
            detailIdx++;
            saveStoreLocked();
            continueDetailLocked();
        }
    }

    // ------------------------------------------------------------ 命令通道

    private void startPoll() {
        poller.postDelayed(new Runnable() {
            @Override public void run() {
                try { handleCommands(); }
                catch (Throwable t) { ctx.log("poll error: " + t); }
                poller.postDelayed(this, 300L);
            }
        }, 300L);
    }

    private void handleCommands() {
        String act = ctx.getConfig("_act_dump", "0");
        if (act != null && !act.equals(lastDumpAct)) {
            lastDumpAct = act;
            ctx.setConfig("_dump_seen", act);
            List<String> uins = parseUins(ctx.getConfig("target_uin", ""));
            ctx.log("dump requested uins=" + uins);
            if (!uins.isEmpty()) enqueueAll(uins);
        }
        String fa = ctx.getConfig("_act_fetch_uin", "0");
        if (fa != null && !fa.equals(lastFetchAct)) {
            lastFetchAct = fa;
            ctx.setConfig("_fetch_seen", fa);
            List<String> one = parseUins(ctx.getConfig("_act_target_uin", ""));
            ctx.log("fetch requested uin=" + one);
            if (!one.isEmpty()) enqueueAll(one);
        }
        String ba = ctx.getConfig("_act_batch", "0");
        if (ba != null && !ba.equals(lastBatchAct)) {
            lastBatchAct = ba;
            ctx.setConfig("_batch_seen", ba);
            List<String> many = parseUins(ctx.getConfig("_act_batch_uins", ""));
            ctx.log("batch requested: " + many);
            if (!many.isEmpty()) enqueueAll(many);
        }
        String sa = ctx.getConfig("_act_stop", "0");
        if (sa != null && !sa.equals(lastStopAct)) {
            lastStopAct = sa;
            ctx.setConfig("_stop_seen", sa);
            ctx.log("stop requested");
            synchronized (this) { stopAllLocked(); }
        }
    }

    private static List<String> parseUins(String raw) {
        List<String> out = new ArrayList<String>();
        if (raw == null) return out;
        for (String s : raw.split("[,，;；\\s]+")) {
            String u = s.trim();
            if (u.matches("\\d{5,12}") && !out.contains(u)) out.add(u);
        }
        return out;
    }

    private void enqueueAll(List<String> uins) {
        synchronized (this) {
            for (String u : uins) {
                if (u.equals(currentUin) || queue.contains(u)) continue;
                while (queue.size() >= 50) queue.poll();
                queue.add(u);
            }
            pumpLocked();
            publishQueueLocked();
        }
    }

    private void pumpLocked() {
        if (currentUin != null || queue.isEmpty()) return;
        currentUin = queue.poll();
        phase = PHASE_LIST;
        tries = 0;
        waiting = false;
        pageNo = 0;
        stagnantPages = 0;
        pageCookie = null;
        hasMore = false;
        items.clear();
        detailQueue.clear();
        detailIdx = 0;
        pendingDetailId = "";
        curTotal = 0;
        curAnswered = 0;
        curRet = 0;
        curOver = false;
        curNick = "";
        // 一律全量：立刻抛弃旧数据、清零落盘并从 0 开始计数
        zeroStoreLocked(currentUin);
        publishQueueLocked();
        postProgressLocked(0);
        sendListPageLocked();
    }

    private void finishUinLocked() {
        saveStoreLocked();
        ctx.log("done uin=" + currentUin + " items=" + items.size());
        postProgressLocked(items.size());
        currentUin = null;
        phase = PHASE_IDLE;
        waiting = false;
        reqSeq++;
        publishQueueLocked();
        pumpLocked();
    }

    private void stopAllLocked() {
        queue.clear();
        currentUin = null;
        phase = PHASE_IDLE;
        waiting = false;
        stagnantPages = 0;
        pageCookie = null;
        pendingDetailId = "";
        detailQueue.clear();
        items.clear();
        reqSeq++;
        postConfig("_queue", "");
        postConfig("_progress", "");
    }

    private void publishQueueLocked() {
        StringBuilder sb = new StringBuilder();
        if (currentUin != null) sb.append(currentUin);
        for (String u : queue) {
            if (sb.length() > 0) sb.append(',');
            sb.append(u);
        }
        postConfig("_queue", sb.toString());
    }

    private void postProgressLocked(int count) {
        if (currentUin == null) return;
        postConfig("_progress", currentUin + ":" + count + ":1:" + System.currentTimeMillis());
    }

    // ------------------------------------------------------------ OIDB 发送

    private void sendOidb(String svc, int cmd, byte[] body) throws Exception {
        Object rt = appRuntime();
        if (rt == null) throw new IllegalStateException("appRuntime null");
        if (selfUin == null || selfUin.isEmpty()) {
            Object u = call(rt, "getCurrentAccountUin");
            if (u != null) {
                String s = String.valueOf(u);
                if (!s.isEmpty() && !"0".equals(s)) selfUin = s;
            }
        }
        // ToServiceMsg 的 uin 必须是「自己的账号」（QQ 的惯例），传目标号会被 MSF 拒
        String uin = (selfUin == null || selfUin.isEmpty())
                ? (currentUin == null ? "" : currentUin) : selfUin;
        pendingCmd = cmd;

        if (trySendViaOidbApi(rt, svc, cmd, body)) {
            ctx.log("sent(OidbApi) " + svc + " uin=" + uin + " bodyLen=" + body.length);
            return;
        }
        byte[] env = oidbEnvelope(cmd, SUB, body);
        Class<?> tsm = ctx.findClass(TSMSG);
        Object msg = tsm.getConstructor(String.class, String.class, String.class)
                .newInstance("mobileqq.service", uin, svc);
        try { tsm.getMethod("setServiceCmd", String.class).invoke(msg, svc); } catch (Throwable ignored) {}
        try { tsm.getMethod("setServiceName", String.class).invoke(msg, "mobileqq.service"); } catch (Throwable ignored) {}
        try { tsm.getMethod("setUin", String.class).invoke(msg, uin); } catch (Throwable ignored) {}
        tsm.getMethod("putWupBuffer", byte[].class).invoke(msg, (Object) env);

        Method send = sendToServiceMethod;
        if (send == null) {
            send = findSendToService(rt);
            if (send != null) sendToServiceMethod = send;
        }
        if (send == null) throw new NoSuchMethodException("AppInterface.sendToService");
        send.invoke(rt, msg);
        ctx.log("sent " + svc + " uin=" + uin + " bodyLen=" + body.length);
    }

    private Object observer;
    private Object oidbWrapperObj;

    private Object oidbWrapper() throws Exception {
        if (oidbWrapperObj == null) {
            Class<?> ow = ctx.findClass("com.tencent.mobileqq.app.OidbWrapper");
            oidbWrapperObj = ow.getConstructor().newInstance();
        }
        return oidbWrapperObj;
    }

    private void attachObserver(Object msg) {
        try {
            Class<?> bo = ctx.findClass("com.tencent.mobileqq.app.BusinessObserver");
            if (observer == null) {
                observer = java.lang.reflect.Proxy.newProxyInstance(bo.getClassLoader(), new Class<?>[]{bo},
                        new java.lang.reflect.InvocationHandler() {
                            @Override public Object invoke(Object proxy, Method method, Object[] args) {
                                String mn = method.getName();
                                try {
                                    if ("onUpdate".equals(mn) && args != null && args.length == 3) {
                                        onObserverUpdate((Integer) args[0], (Boolean) args[1], args[2]);
                                        return null;
                                    }
                                    if ("toString".equals(mn)) return "qxw-anon-observer";
                                    if ("hashCode".equals(mn)) return System.identityHashCode(proxy);
                                    if ("equals".equals(mn)) return proxy == (args == null ? null : args[0]);
                                } catch (Throwable t) {
                                    ctx.log("observer cb err: " + t);
                                }
                                return null;
                            }
                        });
            }
            Object ow = oidbWrapper();
            for (Method m : ow.getClass().getMethods()) {
                if (!"addBusinessObserver".equals(m.getName()) || m.getParameterTypes().length != 3) continue;
                Object recv = java.lang.reflect.Modifier.isStatic(m.getModifiers()) ? null : ow;
                m.invoke(recv, msg, observer, Boolean.TRUE);
                ctx.log("observer attached");
                return;
            }
            ctx.log("addBusinessObserver not found");
        } catch (Throwable t) {
            ctx.log("attach observer failed: " + t);
        }
    }

    private void onObserverUpdate(int type, boolean success, Object data) {
        try {
            ctx.log("observer update type=" + type + " ok=" + success + " data="
                    + (data == null ? "null"
                    : data.getClass().getName() + (data instanceof byte[] ? " len=" + ((byte[]) data).length : "")));
            byte[] buf = null;
            if (data instanceof byte[]) buf = (byte[]) data;
            else if (data != null) {
                try {
                    Object bb = call(data, "toByteArray");
                    if (bb instanceof byte[]) buf = (byte[]) bb;
                } catch (Throwable ignored) {}
            }
            if (buf == null) return;
            if (pendingCmd == CMD_EC4) handleEc4(buf);
            else if (pendingCmd == CMD_ECF) handleEcf(buf);
        } catch (Throwable t) {
            ctx.log("onObserverUpdate err: " + t);
        }
    }

    private Object oidbApi;
    private Object oidbApiCb;

    private boolean trySendViaOidbApi(Object rt, String svc, int cmd, byte[] body) {
        try {
            Class<?> io = ctx.findClass("com.tencent.qqnt.aio.adapter.api.IOidbApi");
            if (oidbApi == null) {
                Class<?> qr = ctx.findClass("com.tencent.mobileqq.qroute.QRoute");
                oidbApi = qr.getMethod("api", Class.class).invoke(null, io);
            }
            if (oidbApi == null) { ctx.log("QRoute.api(IOidbApi) null"); return false; }

            if (oidbApiCb == null) {
                Class<?> cb = ctx.findClass("com.tencent.qqnt.aio.adapter.api.IOidbApi$a");
                oidbApiCb = java.lang.reflect.Proxy.newProxyInstance(cb.getClassLoader(),
                        new Class<?>[]{cb}, new java.lang.reflect.InvocationHandler() {
                            @Override public Object invoke(Object proxy, Method method, Object[] args) {
                                String mn = method.getName();
                                try {
                                    if ("onResult".equals(mn) && args != null && args.length == 3) {
                                        int code = args[0] == null ? -1 : ((Integer) args[0]).intValue();
                                        byte[] data = args[1] instanceof byte[] ? (byte[]) args[1] : null;
                                        ctx.log("oidbapi onResult code=" + code
                                                + " len=" + (data == null ? -1 : data.length));
                                        if (data != null && data.length > 0) {
                                            if (pendingCmd == CMD_EC4) handleEc4(data);
                                            else if (pendingCmd == CMD_ECF) handleEcf(data);
                                        } else {
                                            synchronized (AnonymousQaPlugin.this) {
                                                if (waiting && currentUin != null) {
                                                    waiting = false;
                                                    retryCurrentLocked(reqSeq);
                                                }
                                            }
                                        }
                                        return null;
                                    }
                                    if ("toString".equals(mn)) return "qxw-oidbapi-cb";
                                    if ("hashCode".equals(mn)) return System.identityHashCode(proxy);
                                    if ("equals".equals(mn)) return proxy == (args == null ? null : args[0]);
                                } catch (Throwable t) {
                                    ctx.log("oidbapi cb err: " + t);
                                }
                                return null;
                            }
                        });
            }

            for (Method m : io.getMethods()) {
                if (!"sendOIDBRequest".equals(m.getName()) || m.getParameterTypes().length != 6) continue;
                m.invoke(oidbApi, rt, body, svc, cmd, SUB, oidbApiCb);
                return true;
            }
            ctx.log("sendOIDBRequest method not found");
        } catch (Throwable t) {
            ctx.log("OidbApi send err: " + t);
        }
        return false;
    }

    private static Method findSendToService(Object rt) {
        Class<?> c = rt.getClass();
        while (c != null) {
            for (Method m : c.getDeclaredMethods()) {
                if (!"sendToService".equals(m.getName()) || m.getParameterTypes().length != 1) continue;
                if (m.getParameterTypes()[0].getName().endsWith("ToServiceMsg")) {
                    m.setAccessible(true);
                    return m;
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static byte[] oidbEnvelope(int cmd, int sub, byte[] body) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        putVarint(o, ((long) 1 << 3) | 0);
        putVarint(o, cmd);
        putVarint(o, ((long) 2 << 3) | 0);
        putVarint(o, sub);
        putVarint(o, ((long) 4 << 3) | 2);
        putVarint(o, body.length);
        o.write(body, 0, body.length);
        return o.toByteArray();
    }

    private static void putVarint(ByteArrayOutputStream o, long v) {
        while (true) {
            int b = (int) (v & 0x7f);
            v >>>= 7;
            if (v != 0) o.write(b | 0x80);
            else { o.write(b); return; }
        }
    }

    /** 信封判定：首个字段是 f1 varint == expectCmd → 是信封（取 f4 为 body），否则整个就是 body。 */
    private byte[] extractOidbBody(byte[] buf, int expectCmd) {
        if (buf == null || buf.length == 0) return null;
        try {
            // fromServiceMsg.getWupBuffer 前带 4 字节大端长度（=整个 buffer 长度）→ 剥掉
            if (buf.length > 4) {
                int n = ((buf[0] & 0xff) << 24) | ((buf[1] & 0xff) << 16)
                        | ((buf[2] & 0xff) << 8) | (buf[3] & 0xff);
                if (n == buf.length) {
                    byte[] nb = new byte[buf.length - 4];
                    System.arraycopy(buf, 4, nb, 0, nb.length);
                    buf = nb;
                }
            }
            PbReader r = new PbReader(buf);
            long k = r.varint();
            int f = (int) (k >>> 3), w = (int) (k & 7);
            if (f == 1 && w == 0) {
                long cmd = r.varint();
                if (cmd == expectCmd) {
                    int err = 0;
                    byte[] body = null;
                    while (r.has()) {
                        long kk = r.varint();
                        int fn = (int) (kk >>> 3), wn = (int) (kk & 7);
                        if (fn == 4 && wn == 2) body = r.bytes();
                        else if (fn == 3 && wn == 0) err = (int) r.varint();
                        else r.skip(wn);
                    }
                    if (err != 0) ctx.log("oidb err=" + err + " cmd=" + Integer.toHexString(expectCmd));
                    return body;
                }
            }
        } catch (Throwable t) {
            // 不是信封 → 按裸 body 处理
        }
        return buf;
    }

    private Object appRuntime() {
        try {
            Class<?> mqq = ctx.findClass("mqq.app.MobileQQ");
            Field sf = mqq.getDeclaredField("sMobileQQ");
            sf.setAccessible(true);
            Object s = sf.get(null);
            if (s == null) return null;
            try {
                Object r = call(s, "peekAppRuntime");
                if (r != null) return r;
            } catch (Throwable ignored) {}
            return field(s, "mAppRuntime");
        } catch (Throwable t) {
            ctx.log("appRuntime err: " + t);
            return null;
        }
    }

    // ------------------------------------------------------------ POST helpers（IPC 不在锁里）

    private void postConfig(final String key, final String value) {
        Handler h = pub;
        if (h == null) return;
        h.post(new Runnable() {
            @Override public void run() {
                try { ctx.setConfig(key, value); } catch (Throwable ignored) {}
            }
        });
    }

    private void postPutData(final String key, final String value) {
        Handler h = pub;
        if (h == null) return;
        h.post(new Runnable() {
            @Override public void run() {
                try { ctx.putData(key, value); } catch (Throwable ignored) {}
            }
        });
    }

    // ------------------------------------------------------------ store

    private File qqxwDir() {
        File base = ctx.filesDir();
        if (base == null) throw new IllegalStateException("no filesDir");
        return new File(base, "qqxw");
    }

    private File perUinFile(String uin) {
        return new File(qqxwDir(), "anonymous_qa_" + uin + ".json");
    }

    private String loadSavedNick(String uin) {
        try {
            File f = perUinFile(uin);
            if (!f.exists()) return "";
            byte[] b = readAll(f);
            if (b == null || b.length == 0) return "";
            return new JSONObject(new String(b, StandardCharsets.UTF_8)).optString("nick", "");
        } catch (Throwable t) {
            return "";
        }
    }

    private static byte[] readAll(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] tmp = new byte[8192];
            int n;
            while ((n = in.read(tmp)) > 0) o.write(tmp, 0, n);
            return o.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    private void zeroStoreLocked(String uinOverride) {
        try {
            JSONObject root = new JSONObject();
            root.put("uin", uinOverride);
            root.put("nick", "");
            root.put("updatedAt", System.currentTimeMillis());
            root.put("count", 0);
            root.put("total", 0);
            root.put("answered", 0);
            root.put("fetchOver", false);
            root.put("ret", 0);
            root.put("items", new JSONArray());
            String text = root.toString();
            File dir = qqxwDir();
            if (dir != null && !dir.exists()) dir.mkdirs();
            writeFile(perUinFile(uinOverride), text);
            postPutData("anonymous_qa_" + uinOverride, text);
            writeFile(new File(qqxwDir(), "anonymous_qa.json"), text);
            postPutData("anonymous_qa", text);
        } catch (Throwable t) {
            ctx.log("zero store error: " + t);
        }
    }

    private void saveStoreLocked(String uinOverride) {
        try {
            List<JSONObject> sorted = new ArrayList<JSONObject>(items.values());
            Collections.sort(sorted, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) {
                    long ta = a.optLong("questTime", a.optLong("time", 0L));
                    long tb = b.optLong("questTime", b.optLong("time", 0L));
                    if (ta != tb) return ta > tb ? -1 : 1;
                    return a.optString("id", "").compareTo(b.optString("id", ""));
                }
            });
            JSONArray arr = new JSONArray();
            for (JSONObject o : sorted) arr.put(o);
            JSONObject root = new JSONObject();
            root.put("uin", uinOverride);
            root.put("nick", curNick == null ? "" : curNick);
            root.put("updatedAt", System.currentTimeMillis());
            root.put("count", arr.length());
            root.put("total", curTotal);
            root.put("answered", curAnswered);
            root.put("fetchOver", curOver);
            root.put("ret", curRet);
            root.put("items", arr);
            String text = root.toString();

            File dir = qqxwDir();
            if (dir != null && !dir.exists()) dir.mkdirs();
            writeFile(perUinFile(uinOverride), text);
            postPutData("anonymous_qa_" + uinOverride, text);

            // legacy 文件的 uin 必须写「数据真正所属的那个号」，不能写成 selfUin：
            // 壳 SignStore.readUinOf 会用 legacy.uin == 查询号 做回退，写成 selfUin 会把
            // 刚抓的别人的数据冒充成「我自己的」，账户列表两个号显示同一个条数。
            JSONObject agg = new JSONObject(text);
            agg.put("uin", uinOverride);
            String aggText = agg.toString();
            writeFile(new File(qqxwDir(), "anonymous_qa.json"), aggText);
            postPutData("anonymous_qa", aggText);
            ctx.log("saved uin=" + uinOverride + " items=" + arr.length());
        } catch (Throwable t) {
            ctx.log("save store error: " + t);
        }
    }

    private void saveStoreLocked() {
        if (currentUin != null) saveStoreLocked(currentUin);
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

    private Object newPb(String clsName, byte[] body) throws Exception {
        Class<?> cls = ctx.findClass(clsName);
        Object o = cls.newInstance();
        cls.getMethod("mergeFrom", byte[].class).invoke(o, (Object) body);
        return o;
    }

    private void setPbLong(Object req, String fieldName, long v) throws Exception {
        Object f = field(req, fieldName);
        if (f == null) return;
        f.getClass().getMethod("set", long.class).invoke(f, v);
    }

    private void setPbInt(Object req, String fieldName, int v) throws Exception {
        Object f = field(req, fieldName);
        if (f == null) return;
        f.getClass().getMethod("set", int.class).invoke(f, v);
    }

    private void setPbStr(Object req, String fieldName, String v) throws Exception {
        Object f = field(req, fieldName);
        if (f == null) return;
        f.getClass().getMethod("set", String.class).invoke(f, v);
    }

    private void setPbBytes(Object req, String fieldName, byte[] v) throws Exception {
        Object f = field(req, fieldName);
        if (f == null) return;
        Object bs = ctx.findClass(BMI).getMethod("copyFrom", byte[].class).invoke(null, (Object) v);
        for (Method m : f.getClass().getMethods()) {
            if (!"set".equals(m.getName()) || m.getParameterTypes().length != 1) continue;
            if (m.getParameterTypes()[0].isInstance(bs)) {
                m.invoke(f, bs);
                return;
            }
        }
        throw new NoSuchMethodException("no set(ByteStringMicro) on " + f.getClass().getName());
    }

    private static byte[] bytesOf(Object o) {
        if (o == null) return null;
        if (o instanceof byte[]) return (byte[]) o;
        try {
            Object b = o.getClass().getMethod("toByteArray").invoke(o);
            if (b instanceof byte[]) return (byte[]) b;
        } catch (Throwable ignored) {}
        return null;
    }

    /** RspBody 里可能带 f7 = 目标昵称（QQ 自己的 pb 类没这个字段，手动扫一下）。 */
    private static String nickFromRaw(byte[] body) {
        try {
            PbReader r = new PbReader(body);
            while (r.has()) {
                long k = r.varint();
                int f = (int) (k >>> 3), w = (int) (k & 7);
                if (f == 7 && w == 2) return new String(r.bytes(), StandardCharsets.UTF_8);
                r.skip(w);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private JSONObject questJson(Object q) throws Exception {
        String id = strOf(pbGet(q, "str_id"));
        String quest = clean(strOf(pbGet(q, "str_quest")));
        String ans = clean(strOf(pbGet(q, "str_ans")));
        if (quest.isEmpty()) return null;
        long questTime = toLong(pbGet(q, "uint64_time"));
        long ansTime = toLong(pbGet(q, "uint64_ans_time"));
        long questUin = toLong(pbGet(q, "uint64_quest_uin"));
        long praiseNum = toLong(pbGet(q, "uint64_praise_num"));
        long commentNum = toLong(pbGet(q, "uint64_comment_num"));
        long viewNum = toLong(pbGet(q, "uint64_show_times"));
        long showType = toLong(pbGet(q, "uint64_show_type"));
        long beenPraised = toLong(pbGet(q, "uint64_been_praised"));
        String likeKey = strOf(pbGet(q, "str_like_key"));

        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("quest", quest);
        o.put("answer", ans);
        o.put("questTime", questTime);
        o.put("ansTime", ansTime);
        o.put("questUin", questUin);
        o.put("private", showType == 1);
        o.put("praiseNum", praiseNum);
        o.put("commentNum", commentNum);
        o.put("viewNum", viewNum);
        o.put("beenPraised", beenPraised);
        o.put("likeKey", likeKey);

        JSONArray rptComments = new JSONArray();
        JSONArray likes = new JSONArray();
        Object cs = pbGet(q, "rpt_comment");
        if (cs instanceof List) {
            for (Object c : (List<?>) cs) {
                JSONObject co = new JSONObject();
                co.put("text", clean(strOf(pbGet(c, "str_comment"))));
                co.put("nick", clean(strOf(pbGet(c, "str_from_nick"))));
                co.put("time", toLong(pbGet(c, "uint64_time")));
                rptComments.put(co);
            }
        }
        Object ps = pbGet(q, "rpt_praise");
        if (ps instanceof List) {
            for (Object p : (List<?>) ps) {
                String n = strOf(pbGet(p, "str_from_nick"));
                if (!n.isEmpty()) likes.put(n);
            }
        }
        o.put("rptComments", rptComments);
        o.put("praises", likes);

        // 复用「历史个签」详情页的渲染字段
        o.put("text", "问：" + quest + "\n答：" + (ans.isEmpty() ? "—" : ans));
        o.put("time", questTime);
        o.put("feedsId", id.isEmpty() ? String.valueOf(questTime) : id);
        o.put("likes", likes);
        o.put("totalLikeNum", praiseNum);
        JSONArray scs = new JSONArray();
        if (cs instanceof List) {
            for (Object c : (List<?>) cs) {
                String ct = clean(strOf(pbGet(c, "str_comment")));
                if (ct.isEmpty()) continue;
                JSONObject co = new JSONObject();
                co.put("user", clean(strOf(pbGet(c, "str_from_nick"))));
                co.put("text", ct);
                scs.put(co);
            }
        }
        o.put("comments", scs);
        return o;
    }

    private static Object field(Object o, String name) {
        if (o == null) return null;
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
        if (o == null) throw new NullPointerException(name);
        Class<?> c = o.getClass();
        while (c != null) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(name) || m.getParameterTypes().length != args.length) continue;
                try {
                    m.setAccessible(true);
                    return m.invoke(o, args);
                } catch (IllegalArgumentException ignored) {
                }
            }
            c = c.getSuperclass();
        }
        throw new NoSuchMethodException(name);
    }

    private static Object pbGet(Object holder, String fieldName) throws Exception {
        Object f = field(holder, fieldName);
        if (f == null) return null;
        return f.getClass().getMethod("get").invoke(f);
    }

    /** QQ 的 PBStringField 会带 \u0000 填充：去掉。 */
    private static String clean(String s) {
        if (s == null) return "";
        if (s.indexOf('\u0000') >= 0) s = s.replace("\u0000", "");
        return s;
    }

    private static String strOf(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static int toInt(Object o, int def) {
        if (o instanceof Number) return ((Number) o).intValue();
        try { return Integer.parseInt(String.valueOf(o)); } catch (Throwable t) { return def; }
    }

    private static long toLong(Object o) {
        if (o instanceof Number) return ((Number) o).longValue();
        try { return Long.parseLong(String.valueOf(o)); } catch (Throwable t) { return 0L; }
    }

    private static boolean boolOf(Object o) {
        return o instanceof Boolean && (Boolean) o;
    }

    private static String hex(byte[] b, int n) {
        if (b == null) return "null";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, b.length); i++) sb.append(String.format("%02x", b[i] & 0xff));
        return sb.toString();
    }

    private static String abbrev(String s) {
        if (s == null) return "";
        return s.length() <= 60 ? s : s.substring(0, 60) + "…";
    }

    /** 极简 protobuf 读取器 */
    private static final class PbReader {
        final byte[] b;
        int p;

        PbReader(byte[] b) { this.b = b; }

        boolean has() { return p < b.length; }

        long varint() {
            long r = 0;
            int s = 0;
            while (true) {
                int c = b[p++] & 0xff;
                r |= (long) (c & 0x7f) << s;
                s += 7;
                if ((c & 0x80) == 0) return r;
            }
        }

        byte[] bytes() {
            int n = (int) varint();
            byte[] out = new byte[n];
            System.arraycopy(b, p, out, 0, n);
            p += n;
            return out;
        }

        void skip(int wire) {
            if (wire == 0) varint();
            else if (wire == 1) p += 8;
            else if (wire == 2) { int n = (int) varint(); p += n; }
            else if (wire == 5) p += 4;
            else throw new RuntimeException("bad wire " + wire);
        }
    }
}