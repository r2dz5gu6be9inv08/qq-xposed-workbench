package com.operit.qqxposed.plugin.qzonedump;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import com.operit.qqxposed.api.PluginContext;
import com.operit.qqxposed.api.QqPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * QQ空间下载 · 走 QQ 内部 QZone 协议（不用 cookie，不用 HTTP）。
 *
 * QQ 9.3.95 内部链路（classes9 / classes22 反编译确认）：
 *   com.qzone.feed.business.protocol.QZoneGetFriendFeedsRequest
 *     extends com.qzone.common.requestengine.request.WnsRequest extends ...QZoneRequest
 *     构造：<init>(int cmd, int refresh_type, int relation_type, int count,
 *                  long ownerUin, boolean supportPiece, long busiParam78, NS_MOBILE_FEEDS.s_gps gps)
 *     字段：ownerUin(J) / hostUin(J) / feedsReq(NS_MOBILE_FEEDS.mobile_feeds_req) / req / rsp
 *     cmd 由私有静态 getCmdString(int) 映射（"getProfileFeeds" 等）
 *   发送：new QZoneTask(QZoneRequest, Handler, IQZoneServiceListener, int what)
 *         → QZoneBusinessLooper.getInstance().runTask(task)
 *   回包：QZoneTask.onProtocolResponse(UniAttribute, int, int, String, boolean)
 *         解析后的对象在 task.mRequest.rsp（JceStruct，如 NS_MOBILE_FEEDS.mobile_feeds_rsp）
 *         字段：all_feeds_data(ArrayList) / hasmore / attach_info / ...
 *
 * 交互：面板 input `target_uin` + button `dump`（_act_dump 时间戳命令通道）。
 */
public class QzoneDumpPlugin implements QqPlugin {

    private static final String PROCESS_MAIN = "com.tencent.mobileqq";
    private static final String FEEDS_REQUEST = "com.qzone.feed.business.protocol.QZoneGetFriendFeedsRequest";
    private static final String TASK_CLS = "com.qzone.common.business.task.QZoneTask";
    private static final String LOOPER_CLS = "com.qzone.common.business.QZoneBusinessLooper";
    private static final String QZ_REQUEST_CLS = "com.qzone.common.protocol.request.QZoneRequest";
    private static final String LISTENER_CLS = "com.qzone.common.business.IQZoneServiceListener";
    private static final String S_GPS_CLS = "NS_MOBILE_FEEDS.s_gps";

    private static final int MAX_DEPTH = 8;
    private static final int MAX_ITEMS = 5000;
    private static final long RESPONSE_TIMEOUT_MS = 15000L;
    private static final int MAX_STAGE_RETRIES = 3;
    private static final int MAX_QUEUE = 50;

    private PluginContext ctx;
    private Handler main;
    private Handler poller;
    private Handler pub;

    private String lastDumpAct = "0";
    private String lastFetchAct = "0";
    private String lastBatchAct = "0";
    private String lastStopAct = "0";

    /** 多个 QQ 串行下载：一次只发一个请求，收到回包后再发下一个。 */
    private final ArrayDeque<String> queue = new ArrayDeque<String>();
    private String currentUin;
    private long reqSeq;
    /** 翻页：当前 uin 的 attach_info / 页码 / 上一包 rsp 去重（onProtocolResponse 会进两次）。 */
    private String curAttach = "";
    private int curPage;
    private Object lastRsp;
    /** 当前在途的请求对象（判断迟到回包是不是我们这次发的）。 */
    private Object curReq;
    private String lastFirstKey = "";
    private final Set<String> seenFeedKeys = new LinkedHashSet<String>();
    private int stageRetries;
    /** 当前页第一条带 cell_userinfo 的说说里拿到的「目标 uin 的昵称」（不是登录号昵称）。 */
    private String pageOwnerNick = "";
    private static final int MAX_PAGES = 200;
    private static final int MAX_MOOD_PAGES = 200;
    private static final int MAX_VIS_HTTP_PAGES = 30;
    private static final int MAX_MSGB_PAGES = 50;
    private static final int MAX_ALBUM_PAGES = 50;
    private static final int MAX_PHOTO_PAGES = 200;

    /** 每个 uin 的内容阶段：说说 → 访客（相册待做）。 */
    private static final String STAGE_MOOD = "mood";
    private static final String STAGE_VISITOR = "visitor";
    private static final String STAGE_ALBUM = "album";
    /** 说说全文：对 stats.truncated 的说说发 getDetail，取 mobile_detail_rsp.detail_data.singledetail key4 正文。 */
    private static final String STAGE_DETAIL = "detail";
    private JSONArray detailItems;
    private int detailIdx = -1;
    private static final String REQ_VISITOR = "com.qzone.feed.business.protocol.QZoneGetVisitNotifyRequest";
    private static final String REQ_ALBUM_LIST = "com.qzone.album.protocol.QZoneAlbumListRequest";
    private String curStage = STAGE_MOOD;
    private String visPageToken = "";
    private int visPage;
    private static final int MAX_VIS_PAGES = 20;
    private String albumAttach = "";
    private int albumPage;
    private JSONArray albumList;

    @Override
    public String id() {
        return "qzone-dump";
    }

    @Override
    public void onLoad(PluginContext ctx) {
        this.ctx = ctx;
        if (!PROCESS_MAIN.equals(ctx.processName())) return;

        main = new Handler(Looper.getMainLooper());
        HandlerThread t1 = new HandlerThread("qxw-qzone-poll");
        t1.start();
        poller = new Handler(t1.getLooper());
        HandlerThread t2 = new HandlerThread("qxw-qzone-pub");
        t2.start();
        pub = new Handler(t2.getLooper());

        lastDumpAct = ctx.getConfig("_dump_seen", "0");
        lastFetchAct = ctx.getConfig("_fetch_seen", "0");
        lastBatchAct = ctx.getConfig("_batch_seen", "0");
        lastStopAct = ctx.getConfig("_stop_seen", "0");
        ctx.setConfig("_progress", "");
        ctx.setConfig("_queue", "");

        hookTask();
        startPoll();
        ctx.log("qzone-dump loaded");
    }

    // ------------------------------------------------------------ hooks

    private void hookTask() {
        try {
            ctx.hookAllMethods(TASK_CLS, "onProtocolResponse", new PluginContext.Hook() {
                @Override public void before(PluginContext.HookParam p) {
                    try {
                        Object r = readField(p.thisObject(), "mRequest");
                        ctx.log("onProtocolResponse ENTER "
                                + (r == null ? "null" : r.getClass().getSimpleName()));
                    } catch (Throwable ignored) {}
                }
                @Override public void after(PluginContext.HookParam p) {
                    try {
                        ctx.log("onProtocolResponse EXIT throwable=" + p.throwable());
                    } catch (Throwable ignored) {}
                    try {
                        handleTask(p.thisObject());
                    } catch (Throwable t) {
                        ctx.log("handleTask error: " + t);
                    }
                }
            });
            ctx.log("hooked QZoneTask.onProtocolResponse");
        } catch (Throwable t) {
            ctx.log("hook QZoneTask failed: " + t);
        }
        try {
            ctx.hookAllMethods(TASK_CLS, "run", new PluginContext.Hook() {
                @Override public void before(PluginContext.HookParam p) {
                    try {
                        Object t = p.thisObject();
                        Object r = readField(t, "mRequest");
                        ctx.log("QZoneTask.run " + (r == null ? "null" : r.getClass().getSimpleName()));
                    } catch (Throwable ignored) {}
                }
            });
            ctx.log("hooked QZoneTask.run");
        } catch (Throwable t) {
            ctx.log("hook QZoneTask.run failed: " + t);
        }
        try {
            ctx.hookAllMethods(LOOPER_CLS, "handleMessage", new PluginContext.Hook() {
                @Override public void before(PluginContext.HookParam p) {
                    try {
                        Object[] a = p.args();
                        Object msg = a == null || a.length == 0 ? null : a[0];
                        ctx.log("looper.handleMessage what=" + readField(msg, "what"));
                    } catch (Throwable ignored) {}
                }
            });
            ctx.log("hooked QZoneBusinessLooper.handleMessage");
        } catch (Throwable t) {
            ctx.log("hook handleMessage failed: " + t);
        }
        try {
            ctx.hookAllMethods("com.qzone.common.protocol.a", "b", new PluginContext.Hook() {
                @Override public void after(PluginContext.HookParam p) {
                    try {
                        ctx.log("protoHelper.b -> " + p.result() + " appRuntime=" + describeRuntime());
                    } catch (Throwable ignored) {}
                }
            });
            ctx.log("hooked protocol.a.b");
        } catch (Throwable t) {
            ctx.log("hook protocol.a.b failed: " + t);
        }
        try {
            ctx.hookAllMethods("com.qzone.common.servlet.QZoneServlet", "onReceive", new PluginContext.Hook() {
                @Override public void before(PluginContext.HookParam p) {
                    try {
                        Object[] a = p.args();
                        Object msg = a != null && a.length > 1 ? a[1] : null;
                        ctx.log("QZoneServlet.onReceive msg=" + (msg == null ? "null" : msg.getClass().getSimpleName()));
                    } catch (Throwable ignored) {}
                }
            });
            ctx.hookAllMethods("com.qzone.common.servlet.QZoneServlet", "onSend", new PluginContext.Hook() {
                @Override public void before(PluginContext.HookParam p) {
                    try {
                        Object[] a = p.args();
                        Object intent = a != null && a.length > 0 ? a[0] : null;
                        Object packet = a != null && a.length > 1 ? a[1] : null;
                        String sso = callNoArg(packet, "getSSOCommand");
                        Object req = requestOfIntent(intent);
                        StringBuilder sb = new StringBuilder("QZoneServlet.onSend sso=");
                        sb.append(sso);
                        if (req != null) {
                            sb.append(" req=").append(req.getClass().getSimpleName());
                            sb.append(" cmdString=").append(callNoArg(req, "getCmdString"));
                            sb.append(" uniKey=").append(callNoArg(req, "uniKey"));
                            byte[] enc = (byte[]) invokeNoArgRaw(req, "encode");
                            sb.append(" encode=").append(enc == null ? "null" : String.valueOf(enc.length));
                        } else {
                            sb.append(" req=null");
                        }
                        ctx.log(sb.toString());
                    } catch (Throwable t) {
                        ctx.log("onSend log error: " + t);
                    }
                }
            });
            ctx.log("hooked QZoneServlet");
        } catch (Throwable t) {
            ctx.log("hook QZoneServlet failed: " + t);
        }
    }

    private String describeRuntime() {
        try {
            Class<?> mqqCls = ctx.findClass("mqq.app.MobileQQ");
            Field sf = mqqCls.getDeclaredField("sMobileQQ");
            sf.setAccessible(true);
            Object sMobileQQ = sf.get(null);
            if (sMobileQQ == null) return "sMobileQQ=null";
            Object rt = null;
            try {
                Object peek = sMobileQQ.getClass().getMethod("peekAppRuntime").invoke(sMobileQQ);
                rt = peek;
            } catch (Throwable ignored) {}
            if (rt == null) rt = readField(sMobileQQ, "mAppRuntime");
            if (rt == null) return "appRuntime=null";
            Object login = null;
            try {
                login = rt.getClass().getMethod("isLogin").invoke(rt);
            } catch (Throwable ignored) {}
            return "appRuntime=" + rt.getClass().getSimpleName() + " isLogin=" + login;
        } catch (Throwable t) {
            return "describeRuntime err " + t;
        }
    }
    /** 当前登录 QQ 的昵称：QQAppInterface.getCurrentNickname()。 */
    private String selfNickname() {
        try {
            Class<?> mqqCls = ctx.findClass("mqq.app.MobileQQ");
            Field sf = mqqCls.getDeclaredField("sMobileQQ");
            sf.setAccessible(true);
            Object s = sf.get(null);
            if (s == null) return "";
            Object rt = null;
            try { rt = s.getClass().getMethod("peekAppRuntime").invoke(s); } catch (Throwable ignored) {}
            if (rt == null) rt = readField(s, "mAppRuntime");
            if (rt == null) return "";
            Object nk = rt.getClass().getMethod("getCurrentNickname").invoke(rt);
            return nk instanceof String ? (String) nk : "";
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 当前登录 QQ 的 uin：AppRuntime.getCurrentAccountUin()（与 signature-history 插件取法一致）。
     * 壳的「(me)」标记读的是 qzone_mood.json 的 uin 字段 → 必须是这个真实登录号，
     * 以前 rebuildAggregate 写的是「最近更新的那个 uin」→ 抓谁谁就变成「我」。
     */
    private String selfUin() {
        try {
            Class<?> mqqCls = ctx.findClass("mqq.app.MobileQQ");
            Field sf = mqqCls.getDeclaredField("sMobileQQ");
            sf.setAccessible(true);
            Object s = sf.get(null);
            if (s == null) return "";
            Object rt = null;
            try { rt = s.getClass().getMethod("peekAppRuntime").invoke(s); } catch (Throwable ignored) {}
            if (rt == null) rt = readField(s, "mAppRuntime");
            if (rt == null) return "";
            Object u = rt.getClass().getMethod("getCurrentAccountUin").invoke(rt);
            String v = u == null ? "" : String.valueOf(u);
            if (v.isEmpty() || "0".equals(v)) return "";
            return v;
        } catch (Throwable t) {
            return "";
        }
    }


    private void handleTask(Object task) {
        if (task == null) return;
        Object req = readField(task, "mRequest");
        if (req == null) return;
        String rn = req.getClass().getName();
        if (req != curReq) return; // 超时后迟到的无关回包（如 resultCode 301013）直接丢
        if (rn.endsWith("QzoneGetFeedDetailRequest")) {
            handleDetailTask(task);
            return;
        }
        if (rn.endsWith("QZoneGetVisitNotifyRequest")) {
            handleVisitorTask(task);
            return;
        }
        if (rn.endsWith("QZoneAlbumListRequest")) {
            handleAlbumListTask(task);
            return;
        }
        if (rn.endsWith("QZonePhotoListRequest")) {
            handlePhotoListTask(task);
            return;
        }
        if (!rn.endsWith("QZoneGetFriendFeedsRequest")) return;

        Object rsp = readField(req, "rsp");
        Object resultCode = readField(task, "mResultCode");
        long uin = toLong(readField(req, "ownerUin"));
        if (uin <= 0) uin = toLong(readField(req, "hostUin"));
        ctx.log("feeds task response uin=" + uin + " rsp="
                + (rsp == null ? "null" : rsp.getClass().getName())
                + " resultCode=" + resultCode);

        if (rsp != null) {
            if (rsp == lastRsp) return; // onProtocolResponse 会被 hook 两次，同一 rsp 只处理一次
            lastRsp = rsp;
            stageRetries = 0;
            boolean more = processResponse(uin, rsp, resultCode);
            if (more) {
                nextPage(uin);
                return;
            }
        } else {
            setProgress("empty rsp uin=" + uin);
        }
        synchronized (this) {
            if (isCurrent(uin)) advanceAfterMoodLocked(uin);
        }
    }

    /** 说说阶段结束 → 进访客阶段（同一 uin 继续）。 */
    private void advanceAfterMoodLocked(long uin) {
        curStage = STAGE_VISITOR;
        visPageToken = "";
        visPage = 0;
        ctx.log("stage -> visitor uin=" + uin);
        dispatchLocked(currentUin);
    }

    // ------------------------------------------------------------ visitor stage

    private void dumpVisitor(String uin) {
        try {
            long target = Long.parseLong(uin);
            Class<?> reqCls = ctx.findClass(REQ_VISITOR);
            Constructor<?> c = reqCls.getDeclaredConstructor(long.class, String.class);
            c.setAccessible(true);
            Object req = c.newInstance(target, visPageToken == null ? "" : visPageToken);
            curReq = req;
            ctx.log("dispatch visitor uin=" + target + " page=" + visPage
                    + " token=" + (visPageToken == null ? "" : visPageToken.length()));
            try {
                byte[] enc = (byte[]) invokeNoArgRaw(req, "encode");
                ctx.log("visitor encode=" + (enc == null ? "null" : String.valueOf(enc.length)));
            } catch (Throwable t) {
                ctx.log("visitor encode error: " + t);
            }
            Class<?> taskCls = ctx.findClass(TASK_CLS);
            Class<?> qzReqCls = ctx.findClass(QZ_REQUEST_CLS);
            Class<?> listenerCls = ctx.findClass(LISTENER_CLS);
            Constructor<?> tc = taskCls.getConstructor(qzReqCls, Handler.class, listenerCls, int.class);
            Object task = tc.newInstance(req, main, null, 0);
            Class<?> looperCls = ctx.findClass(LOOPER_CLS);
            Object looper = looperCls.getMethod("getInstance").invoke(null);
            looperCls.getMethod("runTask", taskCls).invoke(looper, task);
            setProgress("requesting visitor uin=" + uin);
        } catch (Throwable t) {
            ctx.log("dumpVisitor error: " + t);
            synchronized (this) { advanceAfterVisitorLocked(); }
        }
    }

    private void handleVisitorTask(Object task) {
        Object req = readField(task, "mRequest");
        if (req == null) return;
        Object rsp = readField(req, "rsp");
        Object resultCode = readField(task, "mResultCode");
        ctx.log("visitor task rsp=" + (rsp == null ? "null" : rsp.getClass().getName())
                + " resultCode=" + resultCode);
        if (rsp == null) {
            synchronized (this) { if (currentUin != null) advanceAfterVisitorLocked(); }
            return;
        }
        if (rsp == lastRsp) return; // onProtocolResponse 进两次
        lastRsp = rsp;
        stageRetries = 0;
        boolean more = processVisitorResponse(rsp);
        if (more) {
            synchronized (this) { if (currentUin != null) dispatchLocked(currentUin); }
            return;
        }
        synchronized (this) { if (currentUin != null) advanceAfterVisitorLocked(); }
    }

    // ------------------------------------------------------------ album list stage

    /** 访客阶段结束 → 进相册列表阶段。 */
    private void advanceAfterVisitorLocked() {
        curStage = STAGE_ALBUM;
        ctx.log("stage -> album uin=" + currentUin);
        dispatchLocked(currentUin);
    }

    private void dumpAlbumList(String uin) {
        try {
            long target = Long.parseLong(uin);
            Class<?> reqCls = ctx.findClass(REQ_ALBUM_LIST);
            HashMap<String, String> map = new HashMap<String, String>();
            Constructor<?> c = reqCls.getDeclaredConstructor(
                    long.class, int.class, String.class, boolean.class, HashMap.class);
            c.setAccessible(true);
            Object req = c.newInstance(target, 0, "", false, map);
            curReq = req;
            ctx.log("dispatch album list uin=" + target
                    + " cmdString=" + invokeNoArg(req, "getCmdString")
                    + " uniKey=" + invokeNoArg(req, "uniKey"));
            try {
                byte[] enc = (byte[]) invokeNoArgRaw(req, "encode");
                ctx.log("album list encode=" + (enc == null ? "null" : String.valueOf(enc.length)));
            } catch (Throwable t) {
                ctx.log("album list encode error: " + t);
            }
            Class<?> taskCls = ctx.findClass(TASK_CLS);
            Class<?> qzReqCls = ctx.findClass(QZ_REQUEST_CLS);
            Class<?> listenerCls = ctx.findClass(LISTENER_CLS);
            Constructor<?> tc = taskCls.getConstructor(qzReqCls, Handler.class, listenerCls, int.class);
            Object task = tc.newInstance(req, main, null, 0);
            Class<?> looperCls = ctx.findClass(LOOPER_CLS);
            Object looper = looperCls.getMethod("getInstance").invoke(null);
            looperCls.getMethod("runTask", taskCls).invoke(looper, task);
            setProgress("requesting album uin=" + uin);
        } catch (Throwable t) {
            ctx.log("dumpAlbumList error: " + t);
            synchronized (this) { advanceAfterAlbumListLocked(); }
        }
    }

    private void handleAlbumListTask(Object task) {
        Object req = readField(task, "mRequest");
        if (req == null) return;
        Object rsp = readField(req, "rsp");
        Object resultCode = readField(task, "mResultCode");
        ctx.log("album list task rsp=" + (rsp == null ? "null" : rsp.getClass().getName())
                + " resultCode=" + resultCode);
        boolean more = false;
        if (rsp != null) {
            if (rsp == lastRsp) return;
            lastRsp = rsp;
            stageRetries = 0;
            try {
                // 用 QQ 自己的解析：onJceRespParse(JceStruct) → QZoneAlbumListRequest.a（c = AlbumCacheData 列表）
                Class<?> jceCls = ctx.findClass("com.qq.taf.jce.JceStruct");
                Method parse = req.getClass().getMethod("onJceRespParse", jceCls);
                parse.setAccessible(true);
                Object parsed = parse.invoke(req, rsp);
                JSONArray page = albumsOf(parsed);
                JSONArray merged = new JSONArray();
                if (albumPage > 0 && albumList != null) {
                    for (int i = 0; i < albumList.length(); i++) merged.put(albumList.opt(i));
                }
                for (int i = 0; i < page.length(); i++) merged.put(page.opt(i));
                albumList = merged;
                writeAlbumStore();
                ctx.log("album list page=" + albumPage + " items=" + page.length()
                        + " total=" + merged.length());
                Object hm = readField(rsp, "hasmore");
                boolean hmMore = false;
                if (hm instanceof Number) hmMore = ((Number) hm).intValue() != 0;
                else if (hm instanceof Boolean) hmMore = (Boolean) hm;
                String ai = strOf(readField(rsp, "attach_info"));
                more = hmMore && !ai.isEmpty() && !ai.equals(albumAttach) && albumPage + 1 < MAX_ALBUM_PAGES;
                if (more) {
                    albumAttach = ai;
                    albumPage++;
                }
            } catch (Throwable t) {
                ctx.log("album parse error: " + t);
            }
        }
        if (more) {
            synchronized (this) { if (currentUin != null) dispatchLocked(currentUin); }
            return;
        }
        synchronized (this) { if (currentUin != null) advanceAfterAlbumListLocked(); }
    }

    private JSONArray albumsOf(Object parsed) throws Exception {
        JSONArray arr = new JSONArray();
        if (parsed == null) return arr;
        Object list = readField(parsed, "c");
        if (list instanceof Collection) {
            for (Object ad : (Collection<?>) list) {
                JSONObject o = new JSONObject();
                o.put("id", strOf(readField(ad, "albumid")));
                o.put("name", strOf(readField(ad, "albumname")));
                o.put("desc", strOf(readField(ad, "albumdesc")));
                o.put("count", toLong(readField(ad, "albumnum")));
                Object cov = readField(ad, "coverUrl");
                o.put("cover", strOf(readField(cov, "url")));
                o.put("time", toLong(readField(ad, "lastRefreshTime")) / 1000L);
                arr.put(o);
            }
        }
        return arr;
    }

    private void writeAlbumStore() {
        try {
            String cu = currentUin;
            if (cu == null) return;
            long uin = Long.parseLong(cu);
            JSONObject root = new JSONObject();
            root.put("uin", uin);
            root.put("updatedAt", System.currentTimeMillis());
            root.put("count", albumList == null ? 0 : albumList.length());
            root.put("albums", albumList == null ? new JSONArray() : albumList);
            String text = root.toString();
            writeStore("qzone_album_" + uin + ".json", text);
            postPutData("qzone_album_" + uin, text);
        } catch (Throwable t) {
            ctx.log("writeAlbumStore error: " + t);
        }
    }

    // ------------------------------------------------------------ photo list stage

    private static final String STAGE_PHOTO = "photo";
    private static final String REQ_PHOTO_LIST = "com.qzone.album.protocol.QZonePhotoListRequest";
    private ArrayList<String> photoList;
    private int photoIdx = -1;
    private String photoAlbumId = "";
    private String photoAttach = "";
    private int photoPage;
    private JSONArray photoItems;
    private boolean videoDumped;
    private boolean rspProbed;
    private static final boolean DEBUG_PROBE = false;

    private JSONArray photosOf(Object parsed) throws Exception {
        JSONArray arr = new JSONArray();
        if (parsed == null) return arr;
        Object list = readField(parsed, "e");
        if (list instanceof Collection) {
            for (Object pd : (Collection<?>) list) {
                if (arr.length() >= MAX_ITEMS) break;
                // photo URL 在 picItem.bigUrl (PictureUrl.url)，缩略图在 picItem.currentUrl
                String url = "";
                String thumb = "";
                Object pic = readField(pd, "picItem");
                if (pic != null) {
                    Object bu = readField(pic, "bigUrl");
                    url = strOf(readField(bu, "url"));
                    Object cu = readField(pic, "currentUrl");
                    thumb = strOf(readField(cu, "url"));
                }
                if (url.isEmpty()) url = strOf(readField(pd, "bigUrl"));
                if (url.isEmpty()) url = strOf(readField(pd, "orgUrl"));
                if (url.isEmpty()) url = strOf(readField(pd, "currentUrl"));
                if (thumb.isEmpty()) thumb = strOf(readField(pd, "thumbUrl"));
                if (thumb.isEmpty()) thumb = strOf(readField(pd, "smallUrl"));

                // 视频：picItem.bigUrl 是 photovideo…mp4?ptype=http（实测 404）。
                // 真链在 PhotoCacheData.videodata(VideoInfo) 里 —— 本地反射拿，不用反编译。
                long videoflag = toLong(readField(pd, "videoflag"));
                String vurl = "";
                String vcover = "";
                long vdur = 0L;
                if (videoflag != 0) {
                    Object vd = readField(pd, "videodata");
                    if (vd != null) {
                        if (!videoDumped) {
                            videoDumped = true;
                            ctx.log("videodata fields: " + describeFields(vd));
                        }
                        vurl = urlField(vd, "videoUrl", "originVideoUrl", "downloadVideoUrl",
                                "h265NormalUrl", "highBrUrl", "lowBrUrl");
                        vcover = urlField(vd, "coverUrl", "bigUrl", "originUrl", "currentUrl");
                        vdur = toLong(readField(vd, "videoTime"));
                    }
                }
                if (!vurl.isEmpty()) url = vurl;
                if (!vcover.isEmpty()) thumb = vcover;
                if (thumb.isEmpty()) thumb = url;

                long t = toLong(readField(pd, "shoottime"));
                if (t <= 0) t = toLong(readField(pd, "uploadtime"));
                if (t <= 0) t = toLong(readField(pd, "ctime"));
                JSONObject o = new JSONObject();
                o.put("url", url);
                o.put("thumb", thumb);
                o.put("desc", strOf(readField(pd, "desc")));
                o.put("time", t);
                o.put("video", videoflag != 0);
                if (videoflag != 0) {
                    if (!vurl.isEmpty()) o.put("vurl", vurl);
                    if (!vcover.isEmpty()) o.put("vcover", vcover);
                    if (vdur > 0) o.put("vdur", vdur);
                }
                o.put("album", photoAlbumId);
                o.put("likenum", toLong(readField(pd, "likenum")));
                o.put("cmtnum", toLong(readField(pd, "cmtnum")));
                arr.put(o);
            }
        }
        return arr;
    }

    private void writeAlbumPhotoStore() {
        try {
            String cu = currentUin;
            if (cu == null) return;
            long uin = Long.parseLong(cu);
            JSONObject root = new JSONObject();
            root.put("uin", uin);
            root.put("updatedAt", System.currentTimeMillis());
            root.put("count", photoItems == null ? 0 : photoItems.length());
            root.put("items", photoItems == null ? new JSONArray() : photoItems);
            String text = root.toString();
            writeStore("qzone_albumphoto_" + uin + ".json", text);
            postPutData("qzone_albumphoto_" + uin, text);
        } catch (Throwable t) {
            ctx.log("writeAlbumPhotoStore error: " + t);
        }
    }

    private void advanceAfterAlbumListLocked() {
        photoList = new ArrayList<String>();
        if (albumList != null) {
            for (int i = 0; i < albumList.length(); i++) {
                JSONObject o = albumList.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                if (!id.isEmpty() && o.optLong("count", 0) > 0) photoList.add(id);
            }
        }
        photoIdx = -1;
        nextAlbumLocked();
    }

    private void nextAlbumLocked() {
        photoIdx++;
        if (photoList == null || photoIdx >= photoList.size()) {
            ctx.log("album stage done uin=" + currentUin);
            startDetailPassLocked();
            return;
        }
        photoAlbumId = photoList.get(photoIdx);
        photoAttach = "";
        photoPage = 0;
        curStage = STAGE_PHOTO;
        ctx.log("stage -> photo album=" + photoAlbumId);
        dispatchLocked(currentUin);
    }

    // ------------------------------------------------------------ detail stage (说说全文)

    /** 相册阶段完结 → 对 stats.truncated 的说说逐条发 getDetail 拿全文。 */
    private void startDetailPassLocked() {
        try {
            detailItems = readStoreItems(Long.parseLong(currentUin));
        } catch (Throwable t) {
            detailItems = null;
        }
        detailIdx = -1;
        curStage = STAGE_DETAIL;
        nextDetailLocked();
    }

    private void nextDetailLocked() {
        if (detailItems != null) {
            while (detailIdx + 1 < detailItems.length()) {
                detailIdx++;
                JSONObject it = detailItems.optJSONObject(detailIdx);
                JSONObject st = it == null ? null : it.optJSONObject("stats");
                if (st != null && st.optBoolean("truncated", false)
                        && !st.optString("_cellid", "").isEmpty()) {
                    ctx.log("detail dispatch idx=" + detailIdx);
                    dispatchLocked(currentUin);
                    return;
                }
            }
        }
        ctx.log("detail stage done uin=" + currentUin);
        startHttpStagesLocked();
    }
    // ------------------------------------------------------------ HTTP stage：留言板 + 访客列表（QQ cookie）
    private static final String STAGE_MSGB = "msgb";
    private static final String CGI_MSGB =
            "https://user.qzone.qq.com/proxy/domain/m.qzone.qq.com/cgi-bin/new/get_msgb";
    private static final String CGI_VISITOR_SIMPLE =
            "https://user.qzone.qq.com/proxy/domain/g.qzone.qq.com/cgi-bin/friendshow/cgi_get_visitor_simple";

    private void startHttpStagesLocked() {
        final String u = currentUin;
        curStage = STAGE_MSGB;
        curReq = null;
        ++reqSeq; // 让 detail 阶段的 12s 超时失效（否则它会把 HTTP 阶段直接收尾）
        ctx.log("stage -> msgb(http) uin=" + u);
        Thread th = new Thread(new Runnable() {
            @Override public void run() { runHttpStages(u); }
        }, "qxw-qzone-http");
        th.start();
    }

    private synchronized boolean isHttpActive(String u) {
        return u != null && u.equals(currentUin) && STAGE_MSGB.equals(curStage);
    }

    private void runHttpStages(String u) {
        try {
            String cookie = qzoneCookie();
            if (cookie == null || cookie.isEmpty()) {
                ctx.log("http stages: cookie empty, skip");
            } else {
                ctx.log("http stages: cookie len=" + cookie.length()
                        + " hasSkey=" + cookie.contains("skey=")
                        + " hasPSkey=" + cookie.contains("p_skey="));
                String gtk = gtkOf(cookie);
                if (isHttpActive(u)) fetchMsgb(u, cookie, gtk);
                if (isHttpActive(u)) fetchVisitors(u, cookie, gtk);
                if (isHttpActive(u)) fetchMoodTotal(u, cookie, gtk);
            }
        } catch (Throwable t) {
            ctx.log("http stages error: " + t);
        } finally {
            synchronized (QzoneDumpPlugin.this) {
                if (u != null && u.equals(currentUin) && STAGE_MSGB.equals(curStage)) {
                    finishCurrentLocked();
                }
            }
        }
    }

    /** QQ 自带 webview cookie：SwiftBrowserCookieMonster.g(url) 静态方法。 */
    private String qzoneCookie() {
        try {
            Class<?> cm = ctx.findClass(
                    "com.tencent.mobileqq.webview.swift.component.SwiftBrowserCookieMonster");
            Method g = cm.getMethod("g", String.class);
            String[] urls = {"https://user.qzone.qq.com/", "https://h5.qzone.qq.com/"};
            String best = null;
            for (String url : urls) {
                Object r = g.invoke(null, url);
                if (r instanceof String) {
                    String s = (String) r;
                    ctx.log("cookie url=" + url + " len=" + s.length());
                    if (s.contains("p_skey=")) return s;
                    if (best == null && !s.isEmpty()) best = s;
                }
            }
            return best;
        } catch (Throwable t) {
            ctx.log("qzoneCookie error: " + t);
            return null;
        }
    }

    private static String cookieValue(String cookie, String name) {
        if (cookie == null) return null;
        for (String part : cookie.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            if (part.substring(0, eq).trim().equals(name)) return part.substring(eq + 1).trim();
        }
        return null;
    }

    private static String gtkOf(String cookie) {
        String ps = cookieValue(cookie, "p_skey");
        if (ps == null || ps.isEmpty()) ps = cookieValue(cookie, "skey");
        if (ps == null || ps.isEmpty()) return "0";
        long h = 5381L;
        for (int i = 0; i < ps.length(); i++) h += (h << 5) + ps.charAt(i);
        return String.valueOf(h & 0x7fffffffL);
    }

    private String httpGet(String url, String cookie) {
        java.net.HttpURLConnection conn = null;
        try {
            conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("Cookie", cookie);
            conn.setRequestProperty("Referer", "https://user.qzone.qq.com/");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
            int code = conn.getResponseCode();
            java.io.InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) {
                ctx.log("http " + code + " no stream");
                return null;
            }
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            byte[] raw = bo.toByteArray();
            String s = new String(raw, StandardCharsets.UTF_8);
            // QZone CGI 老接口默认回 GBK：UTF-8 解出替换符就退回 GBK 再试
            if (s.indexOf('\uFFFD') >= 0) {
                try {
                    String g = new String(raw, java.nio.charset.Charset.forName("GBK"));
                    if (g.indexOf('\uFFFD') < 0) {
                        s = g;
                        ctx.log("http " + code + " decoded as GBK");
                    }
                } catch (Throwable ignored) {}
            }
            ctx.log("http " + code + " len=" + s.length());
            if (code != 200) {
                String bs = s.replace('\n', ' ').replace('\r', ' ');
                if (bs.length() > 240) bs = bs.substring(0, 240);
                ctx.log("http " + code + " body: " + bs);
            }
            return s;
        } catch (Throwable t) {
            ctx.log("httpGet error: " + t);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static JSONObject parseJsonp(String s) {
        if (s == null) return null;
        String t = s.trim();
        int a = t.indexOf('(');
        int b = t.lastIndexOf(')');
        if (a > 0 && b > a) t = t.substring(a + 1, b);
        try {
            return new JSONObject(t);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** "YYYY-MM-DD HH:MM:SS" → 秒级时间戳；失败返回 0。 */
    private static long parseDateTimeSec(String s) {
        if (s == null) return 0;
        String t = s.trim();
        if (t.length() < 19) return 0;
        try {
            int y = Integer.parseInt(t.substring(0, 4));
            int mo = Integer.parseInt(t.substring(5, 7));
            int d = Integer.parseInt(t.substring(8, 10));
            int hh = Integer.parseInt(t.substring(11, 13));
            int mm = Integer.parseInt(t.substring(14, 16));
            int ss = Integer.parseInt(t.substring(17, 19));
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.set(y, mo - 1, d, hh, mm, ss);
            c.set(java.util.Calendar.MILLISECOND, 0);
            return c.getTimeInMillis() / 1000L;
        } catch (Throwable e) {
            return 0;
        }
    }

    private static long normTimeSec(Object o) {
        if (o == null) return 0;
        try {
            long v = Long.parseLong(String.valueOf(o).trim());
            if (v > 100000000000L) v = v / 1000L;
            return v;
        } catch (Throwable e) {
            return parseDateTimeSec(String.valueOf(o));
        }
    }

    private void fetchMsgb(String u, String cookie, String gtk) {
        try {
            final int PER = 20;
            JSONArray items = new JSONArray();
            Set<String> seen = new LinkedHashSet<String>();
            int start = 0, pages = 0, total = -1, code = -999, badRetries = 0;
            while (pages < MAX_MSGB_PAGES && isHttpActive(u)) {
                String url = CGI_MSGB + "?uin=" + u + "&hostUin=" + u
                        + "&start=" + start + "&num=" + PER + "&format=jsonp"
                        + "&inCharset=utf-8&outCharset=utf-8&g_tk=" + gtk;
                JSONObject j = parseJsonp(httpGet(url, cookie));
                if (j == null) {
                    badRetries++;
                    ctx.log("msgb: bad json start=" + start + " retry=" + badRetries);
                    if (badRetries >= 3) break;
                    try { Thread.sleep(600L * badRetries); } catch (InterruptedException ignored) {}
                    continue;
                }
                badRetries = 0;
                code = j.optInt("code", -999);
                JSONObject data = j.optJSONObject("data");
                JSONArray list = data == null ? null : data.optJSONArray("commentList");
                if (data != null && data.has("total")) {
                    int dt = data.optInt("total", -1);
                    if (dt > total) total = dt;
                }
                ctx.log("msgb page=" + pages + " start=" + start + " code=" + code
                        + " total=" + total + " items=" + (list == null ? -1 : list.length()));
                if (code != 0 || list == null || list.length() == 0) break;
                pages++;
                int added = 0;
                for (int i = 0; i < list.length(); i++) {
                    JSONObject it = list.optJSONObject(i);
                    if (it == null) continue;
                    String id = it.optString("id", "");
                    long muin = it.optLong("uin", 0);
                    long mtime = parseDateTimeSec(it.optString("pubtime", ""));
                    String content = it.optString("ubbContent", it.optString("htmlContent", ""));
                    String key = !id.isEmpty() ? id : (muin + "|" + mtime + "|" + content);
                    if (!seen.add(key)) continue;
                    JSONObject o = new JSONObject();
                    o.put("id", id);
                    o.put("uin", muin);
                    String nick = it.optString("nickname", "");
                    o.put("name", nick);
                    o.put("content", content);
                    o.put("time", mtime);
                    JSONArray rl = it.optJSONArray("replyList");
                    o.put("replynum", rl == null ? 0 : rl.length());
                    if (rl != null) o.put("replies", rl);
                    items.put(o);
                    added++;
                }
                if (total >= 0 && items.length() >= total) break;
                if (added == 0 && list.length() < PER) break;
                start += list.length();
            }
            if (pages == 0) return;
            JSONObject root = new JSONObject();
            root.put("uin", Long.parseLong(u));
            root.put("updatedAt", System.currentTimeMillis());
            root.put("code", code);
            root.put("total", total >= 0 ? total : items.length());
            root.put("count", items.length());
            root.put("items", items);
            String text = root.toString();
            writeStore("qzone_message_" + u + ".json", text);
            postPutData("qzone_message_" + u, text);
            ctx.log("msgb saved uin=" + u + " count=" + items.length() + " pages=" + pages);
        } catch (Throwable t) {
            ctx.log("fetchMsgb error: " + t);
        }
    }

    private void fetchVisitors(String u, String cookie, String gtk) {
        try {
            final int PER = 30;
            JSONArray items = new JSONArray();
            Set<String> seenVis = new LinkedHashSet<String>();   // 分页会拿到重复页 → 去重
            int today = 0, total = 0, visitornum = 0, pages = 0, start = 0, badRetries = 0;
            while (pages < MAX_VIS_HTTP_PAGES && isHttpActive(u)) {
                String url = CGI_VISITOR_SIMPLE + "?uin=" + u + "&hostUin=" + u
                        + "&start=" + start + "&num=" + PER + "&mod=0&mask=2&format=jsonp"
                        + "&inCharset=utf-8&outCharset=utf-8&g_tk=" + gtk;
                JSONObject j = parseJsonp(httpGet(url, cookie));
                if (j == null) {
                    badRetries++;
                    ctx.log("visitor(http): bad json page=" + pages + " retry=" + badRetries);
                    if (badRetries >= 3) break;
                    try { Thread.sleep(600L * badRetries); } catch (InterruptedException ignored) {}
                    continue;
                }
                badRetries = 0;
                JSONObject data = j.optJSONObject("data");
                JSONArray list = data == null ? null : data.optJSONArray("items");
                int code = j.optInt("code", -999);
                ctx.log("visitor(http) page=" + pages + " code=" + code
                        + " items=" + (list == null ? -1 : list.length()));
                if (list == null || list.length() == 0) break;
                pages++;
                if (pages == 1) {
                    JSONArray mvc = data.optJSONArray("modvisitcount");
                    if (mvc != null && mvc.length() > 0) {
                        JSONObject m0 = mvc.optJSONObject(0);
                        if (m0 != null) {
                            today = m0.optInt("todaycount", 0);
                            total = m0.optInt("totalcount", 0);
                        }
                    }
                    visitornum = data.optInt("count", list.length());
                }
                int before = items.length();
                for (int i = 0; i < list.length(); i++) {
                    JSONObject it = list.optJSONObject(i);
                    if (it == null) continue;
                    long vUin = it.optLong("uin", 0);
                    long vTime = normTimeSec(it.opt("time"));
                    String vKey = vUin + "|" + vTime;
                    if (!seenVis.add(vKey)) continue;   // 下一页又是同一批人 → 不再重复塞
                    String nick = it.optString("nickname", it.optString("name", ""));
                    StringBuilder text = new StringBuilder();
                    if (!nick.isEmpty()) text.append(nick);
                    if (vUin > 0) text.append(text.length() > 0 ? " (" + vUin + ")" : String.valueOf(vUin));
                    JSONObject o = new JSONObject();
                    o.put("text", text.toString());
                    o.put("time", vTime);
                    o.put("uin", vUin);
                    o.put("nick", nick);
                    items.put(o);
                }
                if (items.length() == before) break;      // 这一页全是重复 → 停
                if (list.length() < PER) break;           // 最后一页
                if (total > 0 && items.length() >= total) break;
                start += PER;
            }
            if (pages == 0) return;
            JSONObject root = new JSONObject();
            root.put("uin", Long.parseLong(u));
            root.put("updatedAt", System.currentTimeMillis());
            root.put("capturedAt", System.currentTimeMillis());
            root.put("count", items.length());
            root.put("totalnum", total);
            root.put("todaynum", today);
            root.put("visitornum", visitornum);
            root.put("pages", pages);
            root.put("source", "http");
            root.put("items", items);
            String text = root.toString();
            writeStore("qzone_visitor_" + u + ".json", text);
            postPutData("qzone_visitor_" + u, text);
            ctx.log("visitor(http) saved uin=" + u + " count=" + items.length()
                    + " pages=" + pages + " today=" + today + " total=" + total);
        } catch (Throwable t) {
            ctx.log("fetchVisitors error: " + t);
        }
    }

    /** 说说总数：taotao 的 emotion_cgi_msglist_v6 回包里带 total（feed 协议只回本页 items）。 */
    private static final String CGI_MOOD_LIST =
            "https://user.qzone.qq.com/proxy/domain/taotao.qq.com/cgi-bin/emotion_cgi_msglist_v6";

    private void fetchMoodTotal(String u, String cookie, String gtk) {
        try {
            File dir = qqxwDir();
            File f = dir == null ? null : new File(dir, "qzone_mood_" + u + ".json");
            if (f == null || !f.exists()) return;
            String text = readText(f);
            if (text == null) return;
            JSONObject root = new JSONObject(text);
            JSONArray items = root.optJSONArray("items");

            // 全量重抓：仅用本次 feed 协议的 items 做去重基底，不保留旧 extraItems，始终从 pos=0 开始
            Set<String> haveKeys = new LinkedHashSet<String>();
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject o = items.optJSONObject(i);
                    if (o == null) continue;
                    long ot = o.optLong("time", 0L);
                    String ox = o.optString("text", "");
                    if (ot > 0) haveKeys.add(ot + "|" + ox);
                }
            }
            JSONArray extra = new JSONArray();
            int baseCount = items == null ? 0 : items.length();
            int total = -1;
            int lastCode = -1;
            int pos = 0;
            int pages = 0;
            int noProgress = 0;
            int badRetries = 0;
            final int PER = 20;
            // 这个 CGI 的 pos 分页并不可靠：实测 num=20 时单页只回 10 条，pos=10 又回头吐上一页里
            // 的 7 条。所以：正常按「pos += 本页条数」快进；整页没新内容时改 pos += 1 逐格往前蹭；
            // 拿够 total 才停，连续 12 页无新内容才放弃（total 可能含不可见说说，永远拿不满）。
            while (pages < MAX_MOOD_PAGES && pos < 10000 && isHttpActive(u)) {
                String url = CGI_MOOD_LIST + "?uin=" + u + "&ftype=0&sort=0&pos=" + pos + "&num=" + PER
                        + "&replynum=0&code=0&need_private_comment=1&g_tk=" + gtk + "&format=jsonp&code_version=1";
                JSONObject j = parseJsonp(httpGet(url, cookie));
                if (j == null) {
                    badRetries++;
                    ctx.log("moodlist: bad json at pos=" + pos + " retry=" + badRetries);
                    if (badRetries >= 3) break;
                    try { Thread.sleep(600L * badRetries); } catch (InterruptedException ignored) {}
                    continue;
                }
                badRetries = 0;
                int code = j.optInt("code", -999);
                lastCode = code;
                int t = j.optInt("total", -1);
                if (t > total) total = t;
                JSONArray ml = j.optJSONArray("msglist");
                ctx.log("moodlist pos=" + pos + " code=" + code + " total=" + total
                        + " msglist=" + (ml == null ? -1 : ml.length()));
                if (code != 0 || total < 0) break;
                if (ml == null || ml.length() == 0) break;
                pages++;
                int added = 0;
                for (int i = 0; i < ml.length(); i++) {
                    JSONObject m = ml.optJSONObject(i);
                    if (m == null) continue;
                    long ct = toLong(m.opt("created_time"));
                    if (ct <= 0) continue;
                    String content = m.optString("content", "");
                    String tid = m.optString("tid", "");
                    String mkey = !tid.isEmpty() ? ("tid:" + tid) : (ct + "|" + content);
                    // 同步检查 time|text，避免与 feed 协议同条重复
                    if (haveKeys.contains(ct + "|" + content) || !haveKeys.add(mkey)) continue;
                    if (!tid.isEmpty()) haveKeys.add(ct + "|" + content);
                    JSONObject e = new JSONObject();
                    e.put("text", content);
                    e.put("time", ct);
                    if (!tid.isEmpty()) e.put("tid", tid);
                    e.put("fromMoodlist", true);
                    JSONArray pic = m.optJSONArray("pic");
                    JSONArray media = new JSONArray();
                    if (pic != null) {
                        for (int k = 0; k < pic.length(); k++) {
                            JSONObject p = pic.optJSONObject(k);
                            if (p == null) continue;
                            String pu = p.optString("url3", "");
                            if (pu.isEmpty()) pu = p.optString("url2", "");
                            if (pu.isEmpty()) pu = p.optString("url1", "");
                            if (pu.isEmpty()) pu = p.optString("hd_url", "");
                            if (pu.isEmpty()) continue;
                            JSONObject mm = new JSONObject();
                            mm.put("type", "photo");
                            mm.put("url", pu);
                            media.put(mm);
                        }
                    }
                    if (media.length() > 0) e.put("media", media);
                    extra.put(e);
                    added++;
                }
                int curTotalCount = baseCount + extra.length();
                postConfig("_progress", u + ":" + curTotalCount + ":" + pages + ":" + System.currentTimeMillis());
                if (pages % 10 == 0 && extra.length() > 0) {
                    root.put("extraItems", extra);
                    root.put("moodTotal", total);
                    root.put("moodCursor", 0);
                    root.put("count", curTotalCount);
                    root.put("updatedAt", System.currentTimeMillis());
                    String snap = root.toString();
                    writeStore("qzone_mood_" + u + ".json", snap);
                    postPutData("qzone_mood_" + u, snap);
                }
                if (curTotalCount >= total) break;        // 已拿全
                if (added > 0) {
                    noProgress = 0;
                    pos += ml.length();                   // 正常翻页
                } else {
                    noProgress++;
                    pos += (noProgress <= 5 ? 1 : 5);     // pos 漂移：先逐格蹭再小步跨过重复区
                    if (noProgress >= 12) {
                        ctx.log("moodlist stop: 12 pages no new items at pos=" + pos
                                + " (have=" + curTotalCount + "/" + total + ")");
                        break;
                    }
                }
            }

            if (lastCode != 0 && total < 0) {
                ctx.log("moodlist: give up (code=" + lastCode + ")");
                return;
            }
            root.put("moodCursor", 0);     // 一律全量从 0 开始，不保留续抓游标
            root.put("moodTotal", total);

            // feed 协议只回了前几条（attach total 对不上），msglist 逐页补出来的都放 extraItems
            root.put("extraItems", extra);
            // count 要含 extraItems：壳的 SignStore.count() 只认 count / items.length，
            // 不刷这里会让列表页停在 feed 协议那几条，和详情页头部的 moodTotal 对不上。
            root.put("count", (items == null ? 0 : items.length()) + extra.length());
            root.put("updatedAt", System.currentTimeMillis());   // 让壳的 stampOf 感知到这次补全
            ctx.log("moodlist extra=" + extra.length() + " (items=" + (items == null ? 0 : items.length())
                    + " total=" + total + " pages=" + pages + ")");
            String nt = root.toString();
            writeStore("qzone_mood_" + u + ".json", nt);
            postPutData("qzone_mood_" + u, nt);
            // 汇总文件 qzone_mood.json 也要跟着补 extraItems（面板「N 条」读的是它）
            rebuildAggregate();
        } catch (Throwable t) {
            ctx.log("fetchMoodTotal error: " + t);
        }
    }

    /** QzoneGetFeedDetailRequest(uin, appid, cellid, subid, refresh_type, attach, count, busi_param)。 */
    private void dispatchDetail(String uin) {
        try {
            JSONObject it = detailItems == null ? null : detailItems.optJSONObject(detailIdx);
            JSONObject st = it == null ? null : it.optJSONObject("stats");
            if (st == null) {
                synchronized (this) { nextDetailLocked(); }
                return;
            }
            long target = Long.parseLong(uin);
            int appid = st.optInt("_appid", 0);
            String cellid = st.optString("_cellid", "");
            String subid = st.optString("_subid", "");
            Class<?> reqCls = ctx.findClass("com.qzone.detail.business.protocol.QzoneGetFeedDetailRequest");
            Constructor<?> c = reqCls.getDeclaredConstructor(long.class, int.class, String.class,
                    String.class, int.class, String.class, int.class, Map.class);
            c.setAccessible(true);
            HashMap<Integer, String> busi = new HashMap<Integer, String>();
            Object req = c.newInstance(target, appid, cellid, subid, 1, "", 29, busi);
            curReq = req;
            ctx.log("detail req uin=" + target + " appid=" + appid
                    + " cellid=" + cellid + " subid=" + subid);
            try {
                byte[] enc = (byte[]) invokeNoArgRaw(req, "encode");
                ctx.log("detail encode=" + (enc == null ? "null" : String.valueOf(enc.length)));
            } catch (Throwable t) {
                ctx.log("detail encode error: " + t);
            }
            Class<?> taskCls = ctx.findClass(TASK_CLS);
            Class<?> qzReqCls = ctx.findClass(QZ_REQUEST_CLS);
            Class<?> listenerCls = ctx.findClass(LISTENER_CLS);
            Constructor<?> tc = taskCls.getConstructor(qzReqCls, Handler.class, listenerCls, int.class);
            Object task = tc.newInstance(req, main, null, 0);
            Class<?> looperCls = ctx.findClass(LOOPER_CLS);
            Object looper = looperCls.getMethod("getInstance").invoke(null);
            looperCls.getMethod("runTask", taskCls).invoke(looper, task);
        } catch (Throwable t) {
            ctx.log("dispatchDetail error: " + t);
            synchronized (this) { nextDetailLocked(); }
        }
    }

    private void handleDetailTask(Object task) {
        Object req = readField(task, "mRequest");
        if (req == null) return;
        Object rsp = readField(req, "rsp");
        Object resultCode = readField(task, "mResultCode");
        ctx.log("detail task rsp=" + (rsp == null ? "null" : rsp.getClass().getName())
                + " resultCode=" + resultCode);
        boolean updated = false;
        if (rsp != null) {
            if (rsp == lastRsp) return;
            lastRsp = rsp;
            try {
                Object dd = readField(rsp, "detail_data");
                Object sd = dd == null ? null : readField(dd, "singledetail");
                String txt = textFromMap(sd);
                if (txt != null && !txt.isEmpty()) {
                    JSONObject it = detailItems == null ? null : detailItems.optJSONObject(detailIdx);
                    if (it != null) {
                        it.put("text", txt);
                        JSONObject st = it.optJSONObject("stats");
                        if (st != null) st.put("truncated", false);
                        updated = true;
                    }
                }
            } catch (Throwable t) {
                ctx.log("detail parse error: " + t);
            }
        }
        if (updated) {
            try {
                File dir = qqxwDir();
                File f = new File(dir, "qzone_mood_" + currentUin + ".json");
                String old = readText(f);
                JSONObject root = old == null ? new JSONObject() : new JSONObject(old);
                root.put("items", detailItems);
                root.put("updatedAt", System.currentTimeMillis());
                JSONArray ex = root.optJSONArray("extraItems");
                root.put("count", detailItems.length() + (ex == null ? 0 : ex.length()));
                String text = root.toString();
                saveStore(Long.parseLong(currentUin), text);
                postPutData("qzone_mood_" + currentUin, text);
            } catch (Throwable t) {
                ctx.log("detail save error: " + t);
            }
        }
        synchronized (this) {
            if (currentUin != null) nextDetailLocked();
        }
    }

    /** 从 singlefeed / singledetail 这种 Map<字段号, 字节> 里取 key4 正文。 */
    private static String textFromMap(Object map) {
        if (!(map instanceof Map)) return null;
        for (Map.Entry<?, ?> e : ((Map<?, ?>) map).entrySet()) {
            if (!"4".equals(String.valueOf(e.getKey()))) continue;
            byte[] b = toBytes(e.getValue());
            if (b == null) continue;
            return decodeJceString(b);
        }
        return null;
    }

    private void dumpPhotoList(String uin) {
        try {
            long target = Long.parseLong(uin);
            Class<?> reqCls = ctx.findClass(REQ_PHOTO_LIST);
            HashMap map = new HashMap();
            Constructor<?> c = reqCls.getDeclaredConstructor(
                    long.class, String.class, int.class, int.class, String.class, String.class,
                    long.class, Map.class, boolean.class, int.class, String.class);
            c.setAccessible(true);
            // (uin, albumid, ps=photoPage*40, pn=40, password, curlloc, face_uin=0, busi_param, need_pos, sort_type, attach_info)
            int ps = photoPage * 40;
            Object req = c.newInstance(target, photoAlbumId, ps, 40, "", "", 0L, map, false, 0, photoAttach);
            curReq = req;
            ctx.log("dispatch photo list album=" + photoAlbumId + " page=" + photoPage
                    + " attachLen=" + (photoAttach == null ? 0 : photoAttach.length()));
            try {
                byte[] enc = (byte[]) invokeNoArgRaw(req, "encode");
                ctx.log("photo list encode=" + (enc == null ? "null" : String.valueOf(enc.length)));
            } catch (Throwable t) {
                ctx.log("photo list encode error: " + t);
            }
            Class<?> taskCls = ctx.findClass(TASK_CLS);
            Class<?> qzReqCls = ctx.findClass(QZ_REQUEST_CLS);
            Class<?> listenerCls = ctx.findClass(LISTENER_CLS);
            Constructor<?> tc = taskCls.getConstructor(qzReqCls, Handler.class, listenerCls, int.class);
            Object task = tc.newInstance(req, main, null, 0);
            Class<?> looperCls = ctx.findClass(LOOPER_CLS);
            Object looper = looperCls.getMethod("getInstance").invoke(null);
            looperCls.getMethod("runTask", taskCls).invoke(looper, task);
        } catch (Throwable t) {
            ctx.log("dumpPhotoList error: " + t);
            synchronized (this) { nextAlbumLocked(); }
        }
    }

    private void handlePhotoListTask(Object task) {
        Object req = readField(task, "mRequest");
        if (req == null) return;
        Object rsp = readField(req, "rsp");
        Object resultCode = readField(task, "mResultCode");
        ctx.log("photo list task rsp=" + (rsp == null ? "null" : rsp.getClass().getName())
                + " resultCode=" + resultCode);
        boolean more = false;
        if (rsp != null) {
            if (rsp == lastRsp) return;
            lastRsp = rsp;
            stageRetries = 0;
            try {
                Class<?> jceCls = ctx.findClass("com.qq.taf.jce.JceStruct");
                Method parse = req.getClass().getMethod("onJceRespParse", jceCls);
                parse.setAccessible(true);
                Object parsed = parse.invoke(req, rsp);
                JSONArray page = photosOf(parsed);
                if (photoItems == null) photoItems = new JSONArray();
                for (int i = 0; i < page.length(); i++) photoItems.put(page.opt(i));
                writeAlbumPhotoStore();
                ctx.log("photo list album=" + photoAlbumId + " page=" + photoPage
                        + " items=" + page.length() + " total=" + photoItems.length());
                String ai = strOf(readField(rsp, "attach_info"));
                boolean finish = false;
                Object fo = readField(rsp, "finish");
                if (fo instanceof Number) finish = ((Number) fo).intValue() != 0;
                else if (fo instanceof Boolean) finish = (Boolean) fo;
                more = !finish && !ai.isEmpty() && !ai.equals(photoAttach) && photoPage + 1 < MAX_PHOTO_PAGES;
                if (more) {
                    photoAttach = ai;
                    photoPage++;
                }
            } catch (Throwable t) {
                ctx.log("photo parse error: " + t);
            }
        }
        if (more) {
            synchronized (this) { if (currentUin != null) dispatchLocked(currentUin); }
            return;
        }
        synchronized (this) { if (currentUin != null) nextAlbumLocked(); }
    }

    private boolean processVisitorResponse(Object rsp) {
        try {
            String cu = currentUin;
            if (cu == null) return false;
            long uin = Long.parseLong(cu);
            Object visit = readField(rsp, "visit");
            JSONArray pageItems = new JSONArray();
            int totalnum = 0, todaynum = 0, visitornum = 0;
            if (visit != null) {
                totalnum = (int) toLong(readField(visit, "totalnum"));
                todaynum = (int) toLong(readField(visit, "todaynum"));
                visitornum = (int) toLong(readField(visit, "visitornum"));
                Object dl = readField(visit, "datalist");
                if (dl instanceof Collection) {
                    for (Object it : (Collection<?>) dl) {
                        if (pageItems.length() >= MAX_ITEMS) break;
                        Object user = readField(it, "user");
                        long vUin = toLong(readField(user, "uin"));
                        String nick = strOf(readField(user, "nickname"));
                        String msg = strOf(readField(it, "msg"));
                        long t = toLong(readField(it, "time"));
                        if (t <= 0) t = toLong(readField(user, "vtime"));
                        StringBuilder text = new StringBuilder();
                        if (!nick.isEmpty()) text.append(nick);
                        if (vUin > 0) text.append(text.length() > 0 ? " (" + vUin + ")" : String.valueOf(vUin));
                        if (!msg.isEmpty()) text.append(" · ").append(msg);
                        JSONObject o = new JSONObject();
                        o.put("text", text.toString());
                        o.put("time", t);
                        o.put("uin", vUin);
                        o.put("nick", nick);
                        if (!msg.isEmpty()) o.put("msg", msg);
                        pageItems.put(o);
                    }
                }
            }
            JSONArray merged = new JSONArray();
            if (visPage > 0) {
                JSONArray prev = readVisitorItems(uin);
                if (prev != null) for (int i = 0; i < prev.length(); i++) merged.put(prev.opt(i));
            }
            int added = 0;
            for (int i = 0; i < pageItems.length(); i++) {
                JSONObject o = pageItems.optJSONObject(i);
                if (o == null) continue;
                if (!containsVisitor(merged, o)) {
                    merged.put(o);
                    added++;
                }
            }
            JSONObject root = new JSONObject();
            root.put("uin", uin);
            root.put("updatedAt", System.currentTimeMillis());
            root.put("capturedAt", System.currentTimeMillis());
            root.put("count", merged.length());
            root.put("totalnum", totalnum);
            root.put("todaynum", todaynum);
            root.put("visitornum", visitornum);
            root.put("pages", visPage + 1);
            root.put("items", merged);
            String text = root.toString();
            ctx.log("visitor rsp page=" + visPage + " items=" + pageItems.length()
                    + " total=" + merged.length() + " totalnum=" + totalnum + " uin=" + uin);
            writeStore("qzone_visitor_" + uin + ".json", text);
            postPutData("qzone_visitor_" + uin, text);

            boolean end = false;
            Object eo = readField(rsp, "end");
            if (eo instanceof Boolean) end = (Boolean) eo;
            else if (eo instanceof Number) end = ((Number) eo).intValue() != 0;
            String nextPage = null;
            Object po = readField(rsp, "page");
            if (po instanceof String) nextPage = (String) po;
            boolean more = !end && nextPage != null && !nextPage.isEmpty()
                    && !nextPage.equals(visPageToken) && added > 0
                    && visPage + 1 < MAX_VIS_PAGES;
            if (more) {
                visPageToken = nextPage;
                visPage++;
            } else {
                setProgress("done uin=" + uin + " visitor " + merged.length());
            }
            return more;
        } catch (Throwable t) {
            ctx.log("visitor parse error: " + t);
            return false;
        }
    }

    private JSONArray readVisitorItems(long uin) {
        try {
            File dir = qqxwDir();
            if (dir == null) return null;
            File f = new File(dir, "qzone_visitor_" + uin + ".json");
            if (!f.exists()) return null;
            String text = readText(f);
            if (text == null) return null;
            return new JSONObject(text).optJSONArray("items");
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean containsVisitor(JSONArray arr, JSONObject o) {
        String key = o.optLong("uin", 0L) + "|" + o.optLong("time", 0L) + "|" + o.optString("msg", "");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject p = arr.optJSONObject(i);
            if (p == null) continue;
            String pk = p.optLong("uin", 0L) + "|" + p.optLong("time", 0L) + "|" + p.optString("msg", "");
            if (pk.equals(key)) return true;
        }
        return false;
    }

    private static String strOf(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    /** 字段是 String 或 {url=String} 的对象时取 URL（VideoInfo.videoUrl 是 VideoUrl 对象）。 */
    private static String urlField(Object o, String... names) {
        if (o == null) return "";
        for (String n : names) {
            try {
                Object v = readField(o, n);
                if (v == null) continue;
                String s = v instanceof CharSequence ? v.toString() : strOf(readField(v, "url"));
                if (s != null && s.startsWith("http")) return s;
            } catch (Throwable ignored) {}
        }
        return "";
    }

    /** 探 single_feed：顶层字段 + singlefeed map 的 key 与字节长度。 */
    private void probeFeed(Object o, int idx) {
        try {
            ctx.log("probe single_feed[" + idx + "]: " + describeFields(o));
            Object m = readField(o, "singlefeed");
            if (m instanceof Map) {
                StringBuilder sb = new StringBuilder("probe singlefeed keys[" + idx + "]:");
                for (Map.Entry<?, ?> e : ((Map<?, ?>) m).entrySet()) {
                    byte[] b = toBytes(e.getValue());
                    sb.append(' ').append(e.getKey()).append('=').append(b == null ? -1 : b.length);
                }
                ctx.log(sb.toString());
                File dir = qqxwDir();
                if (!dir.exists()) dir.mkdirs();
                for (Map.Entry<?, ?> e : ((Map<?, ?>) m).entrySet()) {
                    byte[] b = toBytes(e.getValue());
                    if (b == null) continue;
                    File f = new File(dir, "probe_sf_" + idx + "_" + e.getKey() + ".bin");
                    FileOutputStream out = new FileOutputStream(f);
                    try { out.write(b); } finally { out.close(); }
                }
            }
        } catch (Throwable t) {
            ctx.log("probeFeed error: " + t);
        }
    }

    /** 探一个类的构造器与字段签名（为了调 detail 请求）。 */
    private void probeCtors(String cn) {
        try {
            Class<?> c = ctx.findClass(cn);
            StringBuilder sb = new StringBuilder("probe ctors " + cn + ": ");
            for (Constructor<?> k : c.getDeclaredConstructors()) sb.append(k).append(" | ");
            ctx.log(sb.toString());
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                ctx.log("probe field " + cn + "." + f.getName() + " : " + f.getType().getName());
            }
        } catch (Throwable t) {
            ctx.log("probeCtors err " + cn + " " + t);
        }
    }

    /** 试建 MobileQQGetFeedDetailRequest(空 Map)，看 cmd / uniKey / req 结构。 */
    private void probeDetail() {
        try {
            Class<?> c = ctx.findClass("com.qzone.detail.business.protocol.MobileQQGetFeedDetailRequest");
            Constructor<?> k = c.getDeclaredConstructor(Map.class);
            k.setAccessible(true);
            HashMap<String, String> m = new HashMap<String, String>();
            Object r = k.newInstance(m);
            ctx.log("probe detail cmd=" + invokeNoArg(r, "getCmdString")
                    + " uniKey=" + invokeNoArg(r, "uniKey"));
            Object reqObj = readField(r, "req");
            ctx.log("probe detail req=" + describeFields(reqObj));
            try {
                byte[] enc = (byte[]) invokeNoArgRaw(r, "encode");
                ctx.log("probe detail encode=" + (enc == null ? -1 : enc.length));
            } catch (Throwable t2) { ctx.log("probe detail encode err " + t2); }
        } catch (Throwable t) {
            ctx.log("probeDetail err " + t);
        }
    }

    /** 反射列字段名 + 值（调试用：探 videodata 到底有哪些字段）。 */
    private static String describeFields(Object o) {
        if (o == null) return "null";
        StringBuilder sb = new StringBuilder(o.getClass().getName()).append(" {");
        try {
            for (Field f : o.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(o);
                    sb.append(f.getName()).append('=');
                    if (v == null) sb.append("null");
                    else if (v instanceof String || v instanceof Number || v instanceof Boolean) sb.append(v);
                    else sb.append(v.getClass().getSimpleName());
                    sb.append("; ");
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return sb.append('}').toString();
    }

    /** 收到回包：解析 → 按 uin 落盘 + putData → 重算汇总。返回 true = 还有下一页。 */
    private boolean processResponse(long uin, Object rsp, Object resultCode) {
        try {
            if (DEBUG_PROBE && !rspProbed) {
                rspProbed = true;
                ctx.log("probe feeds rsp: " + describeFields(rsp));
                probeCtors("com.qzone.detail.business.protocol.MobileQQGetFeedDetailRequest");
                probeDetail();
            }
            JSONArray pageItems = topLevelSummary(rsp);

            // 翻页：把之前页的 items 接在前面，并按 feedskey / time|text 去重
            JSONArray merged = new JSONArray();
            if (curPage > 0) {
                JSONArray prev = readStoreItems(uin);
                if (prev != null) {
                    for (int i = 0; i < prev.length(); i++) merged.put(prev.opt(i));
                }
            }
            int addedOnPage = 0;
            for (int i = 0; i < pageItems.length(); i++) {
                JSONObject item = pageItems.optJSONObject(i);
                if (item == null) continue;
                String fk = item.optString("feedskey", "");
                String key = !fk.isEmpty() ? fk : (item.optLong("time", 0L) + "|" + item.optString("text", ""));
                if (seenFeedKeys.add(key)) {
                    merged.put(item);
                    addedOnPage++;
                }
            }
            boolean dupPage = curPage > 0 && pageItems.length() > 0 && addedOnPage == 0;
            if (dupPage) {
                ctx.log("page repeated (0 new items) → stop paging uin=" + uin);
                postConfig("_progress", uin + ":" + merged.length() + ":" + (curPage + 1) + ":"
                        + System.currentTimeMillis());
                return false;
            }
            if (pageItems.length() > 0) {
                JSONObject first = pageItems.optJSONObject(0);
                if (first != null) lastFirstKey = first.optString("feedskey", "");
            }

            // 一律全量重抓：不保留旧 extraItems / moodTotal / moodCursor
            JSONObject root = new JSONObject();
            root.put("uin", uin);
            root.put("updatedAt", System.currentTimeMillis());
            root.put("capturedAt", System.currentTimeMillis());
            root.put("resultCode", resultCode == null ? -1 : toLong(resultCode));
            root.put("count", merged.length());
            root.put("pages", curPage + 1);
            // 昵称：优先 cell_userinfo.user.nickname（= 目标 uin 自己的昵称）。
            // 以前直接写 selfNickname()（登录号昵称）→ 抓别人时谁的页面都显示「我」的昵称。只对自己才回退 selfNickname()。
            try {
                String ownerNick = pageOwnerNick == null ? "" : pageOwnerNick;
                if (ownerNick.isEmpty()) {
                    String su = selfUin();
                    boolean isSelf = su != null && !su.isEmpty() && su.equals(String.valueOf(uin));
                    if (isSelf) ownerNick = selfNickname();
                }
                ctx.log("feeds nick probe ownerNick=" + ownerNick + " selfNick=" + selfNickname());
                if (!ownerNick.isEmpty()) root.put("nick", ownerNick);
            } catch (Throwable ignored) {}
            root.put("items", merged);
            String text = root.toString();
            ctx.log("feeds rsp page=" + curPage + " items=" + pageItems.length()
                    + " total=" + merged.length() + " json=" + text.length() + " chars uin=" + uin);

            saveStore(uin, text);
            postPutData("qzone_mood_" + uin, text);
            postConfig("_progress", uin + ":" + merged.length() + ":" + (curPage + 1) + ":"
                    + System.currentTimeMillis());
            rebuildAggregate();

            // 是否继续翻页
            boolean more = false;
            Object hm = readField(rsp, "hasmore");
            if (hm instanceof Number) more = ((Number) hm).intValue() != 0;
            else if (hm instanceof Boolean) more = (Boolean) hm;
            String ai = null;
            Object aio = readField(rsp, "attach_info");
            if (aio instanceof String) ai = (String) aio;
            if (more && (ai == null || ai.isEmpty() || curPage + 1 >= MAX_PAGES)) more = false;
            if (more && ai.equals(curAttach)) more = false; // attach 没变 → 没有下一页
            if (more && dupPage) more = false;             // 内容没变 → 没有下一页
            if (more) {
                curAttach = ai;
                ctx.log("hasmore=1 next attach=" + ai.substring(0, Math.min(60, ai.length())));
            } else {
                setProgress("done uin=" + uin + " " + merged.length() + "条");
            }
            return more;
        } catch (Throwable t) {
            ctx.log("serialize rsp error: " + t);
            return false;
        }
    }

    /** 读整份已落盘的 qzone_mood_<uin>.json（拿 extraItems / moodTotal）。 */
    private JSONObject readStoreRoot(long uin) {
        try {
            File dir = qqxwDir();
            if (dir == null) return null;
            File f = new File(dir, "qzone_mood_" + uin + ".json");
            if (!f.exists()) return null;
            String text = readText(f);
            if (text == null) return null;
            return new JSONObject(text);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 读已落盘的 items（用于翻页累加）。 */
    private JSONArray readStoreItems(long uin) {
        try {
            File dir = qqxwDir();
            if (dir == null) return null;
            File f = new File(dir, "qzone_mood_" + uin + ".json");
            if (!f.exists()) return null;
            String text = readText(f);
            if (text == null) return null;
            JSONObject root = new JSONObject(text);
            return root.optJSONArray("items");
        } catch (Throwable t) {
            return null;
        }
    }

    /** 同一 uin 继续翻下一页。 */
    private void nextPage(long uin) {
        synchronized (this) {
            if (!isCurrent(uin)) return;
            curPage++;
            dispatchLocked(currentUin);
        }
    }

    private boolean isCurrent(long uin) {
        return currentUin != null && currentUin.equals(String.valueOf(uin));
    }

    // ------------------------------------------------------------ command poll

    private void startPoll() {
        poller.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    handleCommands();
                } catch (Throwable t) {
                    ctx.log("poll error: " + t);
                }
                poller.postDelayed(this, 300L);
            }
        }, 300L);
    }

    /** 面板按钮 / 账户页 / 详情页 的所有命令入口。 */
    private void handleCommands() {
        // 面板「下载」按钮：读 target_uin（可多个）
        String act = ctx.getConfig("_act_dump", "0");
        if (act != null && !act.equals(lastDumpAct)) {
            lastDumpAct = act;
            ctx.setConfig("_dump_seen", act);
            String raw = ctx.getConfig("target_uin", "");
            List<String> uins = parseUins(raw);
            if (uins.isEmpty()) {
                ctx.log("bad target_uin: [" + raw + "]");
                setProgress("bad uin");
            } else {
                ctx.log("dump requested uins=" + uins);
                enqueueAll(uins);
            }
        }
        // 账户页「查询」/ 详情页面包屑下拉刷新：抓单个
        String fa = ctx.getConfig("_act_fetch_uin", "0");
        if (fa != null && !fa.equals(lastFetchAct)) {
            lastFetchAct = fa;
            ctx.setConfig("_fetch_seen", fa);
            String tu = ctx.getConfig("_act_target_uin", "");
            List<String> one = parseUins(tu);
            ctx.log("fetch requested uin=" + tu);
            if (!one.isEmpty()) enqueueAll(one);
        }
        // 账户页下拉刷新：批量重抓
        String ba = ctx.getConfig("_act_batch", "0");
        if (ba != null && !ba.equals(lastBatchAct)) {
            lastBatchAct = ba;
            ctx.setConfig("_batch_seen", ba);
            List<String> many = parseUins(ctx.getConfig("_act_batch_uins", ""));
            ctx.log("batch requested: " + many);
            enqueueAll(many);
        }
        // 停止刷新
        String sa = ctx.getConfig("_act_stop", "0");
        if (sa != null && !sa.equals(lastStopAct)) {
            lastStopAct = sa;
            ctx.setConfig("_stop_seen", sa);
            ctx.log("stop requested");
            synchronized (this) {
                stopAllLocked();
            }
        }
    }

    private void enqueueAll(List<String> uins) {
        synchronized (this) {
            for (String u : uins) enqueueLocked(u);
            pumpLocked();
            publishQueueLocked();
        }
    }

    private void stopAllLocked() {
        queue.clear();
        currentUin = null;
        curReq = null;
        curStage = STAGE_MOOD;
        seenFeedKeys.clear();
        stageRetries = 0;
        detailItems = null;
        detailIdx = -1;
        albumList = null;
        photoList = null;
        photoItems = null;
        reqSeq++;
        postConfig("_queue", "");
        postConfig("_progress", "");
    }

    /** 把「当前 + 排队」的 uin 列表写给工作台（_queue，逗号分隔，空 = 空闲）。 */
    private void publishQueueLocked() {
        StringBuilder sb = new StringBuilder();
        if (currentUin != null) sb.append(currentUin);
        for (String u : queue) {
            if (sb.length() > 0) sb.append(',');
            sb.append(u);
        }
        postConfig("_queue", sb.toString());
    }

    // ------------------------------------------------------------ multi-uin queue

    private static List<String> parseUins(String raw) {
        List<String> out = new ArrayList<String>();
        if (raw == null) return out;
        for (String s : raw.split("[,，;；\\s]+")) {
            String u = s.trim();
            if (u.matches("\\d{5,12}") && !out.contains(u)) out.add(u);
        }
        return out;
    }

    private void enqueueLocked(String uin) {
        if (uin == null || uin.isEmpty()) return;
        if (uin.equals(currentUin) || queue.contains(uin)) return;
        while (queue.size() >= MAX_QUEUE) queue.poll();
        queue.add(uin);
    }

    /** 一律全量：抓取开始时立刻抛弃该 uin 的所有旧文件与缓存数据，从 0 计数。 */
    private void zeroAllStores(String uin) {
        try {
            long ts = System.currentTimeMillis();
            long u = Long.parseLong(uin);
            JSONObject empty = new JSONObject();
            empty.put("uin", u);
            empty.put("updatedAt", ts);
            empty.put("capturedAt", ts);
            empty.put("count", 0);
            empty.put("items", new JSONArray());
            String text = empty.toString();
            writeStore("qzone_mood_" + uin + ".json", text);
            postPutData("qzone_mood_" + uin, text);

            JSONObject emptyVis = new JSONObject(text);
            writeStore("qzone_visitor_" + uin + ".json", emptyVis.toString());
            postPutData("qzone_visitor_" + uin, emptyVis.toString());

            JSONObject emptyAlbum = new JSONObject();
            emptyAlbum.put("uin", u);
            emptyAlbum.put("updatedAt", ts);
            emptyAlbum.put("count", 0);
            emptyAlbum.put("albums", new JSONArray());
            writeStore("qzone_album_" + uin + ".json", emptyAlbum.toString());
            postPutData("qzone_album_" + uin, emptyAlbum.toString());

            writeStore("qzone_albumphoto_" + uin + ".json", text);
            postPutData("qzone_albumphoto_" + uin, text);

            writeStore("qzone_message_" + uin + ".json", text);
            postPutData("qzone_message_" + uin, text);
            rebuildAggregate();
        } catch (Throwable t) {
            ctx.log("zeroAllStores error: " + t);
        }
    }

    private void pumpLocked() {
        if (currentUin != null || queue.isEmpty()) return;
        currentUin = queue.poll();
        curAttach = "";
        curPage = 0;
        lastFirstKey = "";
        seenFeedKeys.clear();
        stageRetries = 0;
        curStage = STAGE_MOOD;
        visPageToken = "";
        visPage = 0;
        albumAttach = "";
        albumPage = 0;
        albumList = null;
        photoList = null;
        photoIdx = -1;
        photoAttach = "";
        photoPage = 0;
        photoItems = null;
        detailItems = null;
        detailIdx = -1;
        zeroAllStores(currentUin);
        postConfig("_progress", currentUin + ":0:0:" + System.currentTimeMillis());
        publishQueueLocked();
        dispatchLocked(currentUin);
    }

    /** 发一条请求 + 挂超时（pump 与翻页共用）。须在 synchronized 内调用。 */
    private void dispatchLocked(final String u) {
        final long seq = ++reqSeq;
        try {
            if (STAGE_VISITOR.equals(curStage)) dumpVisitor(u);
            else if (STAGE_ALBUM.equals(curStage)) dumpAlbumList(u);
            else if (STAGE_PHOTO.equals(curStage)) dumpPhotoList(u);
            else if (STAGE_DETAIL.equals(curStage)) dispatchDetail(u);
            else dump(u);
        } catch (Throwable t) {
            ctx.log("dump dispatch error: " + t);
        }
        main.postDelayed(new Runnable() {
            @Override public void run() {
                synchronized (QzoneDumpPlugin.this) {
                    if (seq == reqSeq && u.equals(currentUin)) {
                        ctx.log("timeout stage=" + curStage + " uin=" + u + " retry=" + stageRetries);
                        if (STAGE_DETAIL.equals(curStage)) {
                            nextDetailLocked();
                            return;
                        }
                        if (stageRetries < MAX_STAGE_RETRIES) {
                            stageRetries++;
                            dispatchLocked(u);
                            return;
                        }
                        stageRetries = 0;
                        if (STAGE_MOOD.equals(curStage)) {
                            advanceAfterMoodLocked(Long.parseLong(u));
                        } else if (STAGE_VISITOR.equals(curStage)) {
                            advanceAfterVisitorLocked();
                        } else if (STAGE_ALBUM.equals(curStage)) {
                            advanceAfterAlbumListLocked();
                        } else if (STAGE_PHOTO.equals(curStage)) {
                            nextAlbumLocked();
                        } else {
                            finishCurrentLocked();
                        }
                    }
                }
            }
        }, RESPONSE_TIMEOUT_MS);
    }

    private void finishCurrentLocked() {
        currentUin = null;
        curReq = null;
        pumpLocked();
        publishQueueLocked();
    }

    // ------------------------------------------------------------ request dispatch

    private void dump(String uin) {
        try {
            long target = Long.parseLong(uin);
            Class<?> reqCls = ctx.findClass(FEEDS_REQUEST);

            String cmdName = ctx.getConfig("_cmd_name", "getProfileFeeds");
            if (cmdName == null || cmdName.isEmpty()) cmdName = "getProfileFeeds";
            int cmd = findCmdByString(reqCls, cmdName);
            if (cmd < 0) {
                ctx.log("cannot resolve cmd int for " + cmdName);
                cmd = findCmdByString(reqCls, "getProfileFeeds");
            }
            if (cmd < 0) {
                ctx.log("cannot resolve cmd int for getProfileFeeds");
                setProgress("cmd not found");
                return;
            }
            int refresh = getStaticInt(reqCls, "REFRESH_TYPE_REFRESH_ALL", 1);
            int relation = getStaticInt(reqCls, "RELATION_TYPE_ALL", 0);
            int count = 20;

            // ⚠ 8 参构造只调 setJceStruct(mJceReq)，不会给 QZoneRequest.req 赋值 → encode() 返回 null
            // → QZoneServlet.onSend 发 4 字节空包 → 服务器不回包。
            // 9 参构造 (III String I J Z I) 会把 feedsReq 写进 QZoneRequest.req（见 4b73f0 iput-object）。
            Object req = null;
            try {
                Constructor<?> c9 = reqCls.getDeclaredConstructor(
                        int.class, int.class, int.class, String.class,
                        int.class, long.class, boolean.class, int.class);
                c9.setAccessible(true);
                // (cmd, refresh_type, relation_type, attach_info, count, ownerUin, supportPiece, scene=-1)
                req = c9.newInstance(cmd, refresh, relation, curAttach, count, target, true, -1);
                Object rq = readField(req, "req");
                ctx.log("ctor9 used; req field=" + (rq == null ? "null" : rq.getClass().getSimpleName()));
            } catch (Throwable t9) {
                ctx.log("ctor9 failed: " + t9 + " → fallback ctor8");
                Class<?> sGpsCls = ctx.findClass(S_GPS_CLS);
                Constructor<?> ctor = reqCls.getDeclaredConstructor(
                        int.class, int.class, int.class, int.class,
                        long.class, boolean.class, long.class, sGpsCls);
                ctor.setAccessible(true);
                req = ctor.newInstance(cmd, refresh, relation, count, target, true, 0L, null);
                // 兜底：手动把 mJceReq 塞进 QZoneRequest.req
                try {
                    Object jce = readField(req, "mJceReq");
                    if (jce != null) {
                        Field rf = findField(req.getClass(), "req");
                        if (rf != null) {
                            rf.setAccessible(true);
                            rf.set(req, jce);
                            ctx.log("ctor8 fallback: set req field manually ok");
                        }
                    }
                } catch (Throwable te) {
                    ctx.log("ctor8 manual req set error: " + te);
                }
            }
            if (req == null) {
                ctx.log("dump: request object is null");
                return;
            }
            curReq = req;
            try {
                reqCls.getMethod("setHostUin", long.class).invoke(req, target);
            } catch (Throwable t) {
                ctx.log("setHostUin skip: " + t);
            }
            // 翻页：9 参构造的 attach 参数进的是 busi_param[57]，服务器真正认的是 feedsReq.attach_info
            if (curAttach != null && !curAttach.isEmpty()) {
                try {
                    reqCls.getMethod("setAttachInfo", String.class).invoke(req, curAttach);
                    ctx.log("setAttachInfo ok len=" + curAttach.length());
                } catch (Throwable t) {
                    ctx.log("setAttachInfo failed: " + t);
                }
            }
            try {
                byte[] enc = (byte[]) invokeNoArgRaw(req, "encode");
                ctx.log("request encode=" + (enc == null ? "null" : String.valueOf(enc.length)));
            } catch (Throwable t) {
                ctx.log("request encode error: " + t);
            }
            ctx.log("request uniKey=" + invokeNoArg(req, "uniKey")
                    + " cmd=" + invokeNoArg(req, "getRequestCmd")
                    + " cmdString=" + invokeNoArg(req, "getCmdString")
                    + " cmdName=" + cmdName);

            Class<?> taskCls = ctx.findClass(TASK_CLS);
            Class<?> qzReqCls = ctx.findClass(QZ_REQUEST_CLS);
            Class<?> listenerCls = ctx.findClass(LISTENER_CLS);
            Constructor<?> tc = taskCls.getConstructor(qzReqCls, Handler.class, listenerCls, int.class);
            Object task = tc.newInstance(req, main, null, 0);

            Class<?> looperCls = ctx.findClass(LOOPER_CLS);
            Object looper = looperCls.getMethod("getInstance").invoke(null);
            looperCls.getMethod("runTask", taskCls).invoke(looper, task);

            ctx.log("dispatched QZone feeds uin=" + target + " cmdInt=" + cmd
                    + " refresh=" + refresh + " relation=" + relation + " count=" + count);
            setProgress("requesting uin=" + uin);
        } catch (Throwable t) {
            ctx.log("dump error: " + t);
            setProgress("dump error: " + t);
        }
    }

    private int findCmdByString(Class<?> reqCls, String want) {
        try {
            Method m = reqCls.getDeclaredMethod("getCmdString", int.class);
            m.setAccessible(true);
            for (int i = 0; i < 200; i++) {
                try {
                    Object r = m.invoke(null, i);
                    if (want.equals(r)) return i;
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            ctx.log("findCmdByString error: " + t);
        }
        return -1;
    }

    private int getStaticInt(Class<?> cls, String name, int def) {
        try {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable t) {
            return def;
        }
    }

    // ------------------------------------------------------------ summary / store

    private JSONArray topLevelSummary(Object rsp) {
        JSONArray items = new JSONArray();
        pageOwnerNick = "";
        try {
            Object list = readField(rsp, "all_feeds_data");
            int n = 0;
            if (list instanceof Collection) {
                for (Object o : (Collection<?>) list) {
                    if (n >= MAX_ITEMS) break;
                    if (DEBUG_PROBE) probeFeed(o, n);
                    if (pageOwnerNick.isEmpty()) pageOwnerNick = ownerNickFromFeed(o);
                    JSONObject it = new JSONObject();
                    String txt = feedText(o);
                    // 没有 key4 正文 = 纯图片说说 → text 留空（壳按 media 渲染，text 为空时隐藏正文）。
                    // 以前回退到 describeFeed(o) 会把「feeds: [key=0 val=byte[]] ...」这种调试串
                    // 当成正文写进 qzone_mood_*.json → 页面上就是「一团乱码」。
                    if (txt == null) txt = "";
                    it.put("text", txt);
                    JSONArray media = mediaFromFeed(o);
                    if (media.length() > 0) it.put("media", media);
                    JSONObject stats = statsFromFeed(o);
                    if (stats.length() > 0) it.put("stats", stats);
                    // time 用秒（和历史个签详情页一致：×1000 转 ms 显示）
                    long t = toLong(readField(o, "time"));
                    it.put("time", t > 0 ? t : System.currentTimeMillis() / 1000L);
                    it.put("sub", o == null ? "" : o.getClass().getSimpleName());
                    Object fk = readField(o, "feedskey");
                    if (fk != null) it.put("feedskey", String.valueOf(fk));
                    items.put(it);
                    n++;
                }
            }
            if (items.length() == 0) {
                ctx.log("no all_feeds_data; rsp=" + (rsp == null ? "null" : rsp.getClass().getName()));
            }
        } catch (Throwable t) {
            ctx.log("summary error: " + t);
        }
        return items;
    }

    /**
     * 目标 uin 自己的昵称：singlefeed 经 k(Map) 解码后，字段类型 cell_userinfo 的 user.nickname。
     * （之前用 selfNickname() 是登录号的昵称 → 抓别人时全显示「我」的名字。）
     */
    private String ownerNickFromFeed(Object singleFeed) {
        try {
            Object map = readField(singleFeed, "singlefeed");
            if (!(map instanceof Map)) return "";
            Class<?> kc = ctx.findClass("com.qzone.proxy.feedcomponent.model.k");
            Constructor<?> ktor = kc.getDeclaredConstructor(Map.class);
            ktor.setAccessible(true);
            Object kk = ktor.newInstance(map);
            for (Field f : kc.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                String tn = f.getType().getName();
                if (!tn.endsWith("cell_userinfo")) continue;
                f.setAccessible(true);
                Object cell = f.get(kk);
                if (cell == null) continue;
                Object u = readField(cell, "user");
                String nn = strOf(readField(u, "nickname"));
                if (!nn.isEmpty()) return nn;
            }
        } catch (Throwable t) {
            ctx.log("ownerNick error: " + t);
        }
        return "";
    }

    /**
     * 互动数据 + 截断标记。
     * 用 QQ 自带 com.qzone.proxy.feedcomponent.model.k(Map) 把 singlefeed 的 cell 解出来再反射取值
     * （k 的字段：a=cell_comm e=cell_summary l=cell_comment m=cell_like n=cell_share o=cell_forward f0=cell_forward_list）：
     *   like=cell_like.num, likers=cell_like.likemans[].user.nickname
     *   comment=cell_comment.num, comments=cell_comment.commments[].{user.nickname,content,date}
     *   share=cell_share.num, forward=cell_forward.num, forwarders=cell_forward_list.fwdmans[].user.nickname
     *   view=cell_comm.comment_view_num（浏览量）
     *   truncated=cell_summary.hasmore>0（正文被服务端截断）
     * 按 cell 类型名匹配（不依赖混淆字段名）。
     */
    private JSONObject statsFromFeed(Object singleFeed) {
        JSONObject st = new JSONObject();
        try {
            Object map = readField(singleFeed, "singlefeed");
            if (!(map instanceof Map)) return st;
            Class<?> kc = ctx.findClass("com.qzone.proxy.feedcomponent.model.k");
            Constructor<?> ktor = kc.getDeclaredConstructor(Map.class);
            ktor.setAccessible(true);
            Object kk = ktor.newInstance(map);
            for (Field f : kc.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                String tn = f.getType().getName();
                String simple = tn.substring(tn.lastIndexOf('.') + 1);
                if (!simple.startsWith("cell_")) continue;
                f.setAccessible(true);
                Object cell = f.get(kk);
                if (cell == null) continue;
                try {
                    if ("cell_like".equals(simple)) {
                        st.put("like", toLong(readField(cell, "num")));
                        JSONArray n = namesOf(readField(cell, "likemans"));
                        if (n.length() > 0) st.put("likers", n);
                    } else if ("cell_comment".equals(simple)) {
                        st.put("comment", toLong(readField(cell, "num")));
                        JSONArray c = commentsOf(readField(cell, "commments"));
                        if (c.length() > 0) st.put("comments", c);
                    } else if ("cell_share".equals(simple)) {
                        st.put("share", toLong(readField(cell, "num")));
                    } else if ("cell_forward".equals(simple)) {
                        st.put("forward", toLong(readField(cell, "num")));
                    } else if ("cell_forward_list".equals(simple)) {
                        JSONArray n = namesOf(readField(cell, "fwdmans"));
                        if (n.length() > 0) st.put("forwarders", n);
                    } else if ("cell_comm".equals(simple)) {
                        st.put("view", toLong(readField(cell, "comment_view_num")));
                        Object appid = readField(cell, "appid");
                        if (appid != null) st.put("_appid", toLong(appid));
                    } else if ("cell_id".equals(simple)) {
                        Object cid = readField(cell, "cellid");
                        if (cid != null) st.put("_cellid", String.valueOf(cid));
                        Object sid = readField(cell, "subid");
                        if (sid != null) st.put("_subid", String.valueOf(sid));
                    } else if ("cell_summary".equals(simple)) {
                        if (toLong(readField(cell, "hasmore")) > 0) st.put("truncated", true);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            ctx.log("stats error: " + t);
        }
        return st;
    }

    /** s_likeman / fwdmans 列表 → 昵称数组（最多 30）。 */
    private static JSONArray namesOf(Object list) {
        JSONArray out = new JSONArray();
        if (!(list instanceof Collection)) return out;
        for (Object o : (Collection<?>) list) {
            if (out.length() >= 30) break;
            String n = nicknameOf(o);
            if (n != null && !n.isEmpty()) out.put(n);
        }
        return out;
    }

    /** s_commment 列表 → {name,text,time} 数组（最多 30）。 */
    private static JSONArray commentsOf(Object list) {
        JSONArray out = new JSONArray();
        if (!(list instanceof Collection)) return out;
        for (Object o : (Collection<?>) list) {
            if (out.length() >= 30) break;
            try {
                JSONObject c = new JSONObject();
                String n = nicknameOf(o);
                if (n != null) c.put("name", n);
                Object ct = readField(o, "content");
                if (ct != null) c.put("text", String.valueOf(ct));
                Object dt = readField(o, "date");
                if (dt != null) c.put("time", toLong(dt));
                out.put(c);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** 取 item.user.nickname（item 可能本身就是 s_user）。 */
    private static String nicknameOf(Object item) {
        try {
            Object u = readField(item, "user");
            if (u == null) u = item;
            Object n = readField(u, "nickname");
            return n == null ? null : String.valueOf(n);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * single_feed.singlefeed 是 Map<字段号, 二进制JCE值>；
     * key "4" 是说说正文（QJE string），可 utf-8 解出可读文本。
     */
    private static String feedText(Object singleFeed) {
        try {
            Object map = readField(singleFeed, "singlefeed");
            if (!(map instanceof Map)) return null;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) map).entrySet()) {
                String k = String.valueOf(e.getKey());
                if (!"4".equals(k)) continue;
                byte[] b = toBytes(e.getValue());
                if (b == null) continue;
                return decodeJceString(b);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** singlefeed key "5" = 这条说说自己的媒体（照片/视频），按出现顺序扫 URL 归拢。 */
    private static final Pattern MEDIA_URL_RE = Pattern.compile(
            "https?://(?:photonjmaz\\.photo\\.store\\.qq\\.com|photovideo\\.photo\\.qq\\.com)/[^\\x00-\\x1f\"<>\\\\]+");
    private static final Pattern VIDEO_ID_RE = Pattern.compile(
            "photovideo\\.photo\\.qq\\.com/([0-9]+_[0-9a-z]+)\\.");

    private static JSONArray mediaFromFeed(Object singleFeed) {
        JSONArray out = new JSONArray();
        try {
            Object map = readField(singleFeed, "singlefeed");
            if (!(map instanceof Map)) return out;
            byte[] b = null;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) map).entrySet()) {
                if ("5".equals(String.valueOf(e.getKey()))) { b = toBytes(e.getValue()); break; }
            }
            if (b == null) return out;
            String s = new String(b, StandardCharsets.UTF_8);

            List<String> photoUrls = new ArrayList<String>();
            LinkedHashSet<String> photoSet = new LinkedHashSet<String>();
            LinkedHashSet<String> videoIds = new LinkedHashSet<String>();
            List<JSONObject> videos = new ArrayList<JSONObject>();
            Set<String> usedCover = new LinkedHashSet<String>();
            String lastCover = "";

            Matcher m = MEDIA_URL_RE.matcher(s);
            while (m.find()) {
                String u = m.group();
                if (u.contains("photonjmaz")) {
                    lastCover = u;
                    if (photoSet.add(u)) photoUrls.add(u);
                } else {
                    Matcher idm = VIDEO_ID_RE.matcher(u);
                    String id = idm.find() ? idm.group(1) : u;
                    if (videoIds.add(id)) {
                        JSONObject v = new JSONObject();
                        v.put("type", "video");
                        v.put("url", u);
                        if (!lastCover.isEmpty() && usedCover.add(lastCover)) v.put("cover", lastCover);
                        videos.add(v);
                    }
                    // 其它清晰度（f20/f0 等）只补一次；优先保留先出现的 f30
                }
            }
            for (JSONObject v : videos) out.put(v);
            for (String u : photoUrls) {
                if (usedCover.contains(u)) continue;
                JSONObject p = new JSONObject();
                p.put("type", "photo");
                p.put("url", u);
                out.put(p);
            }
        } catch (Throwable t) {
            // ignore
        }
        return out;
    }

    private static byte[] toBytes(Object v) {
        if (v == null) return null;
        if (v instanceof byte[]) return (byte[]) v;
        if (v instanceof Collection) {
            Collection<?> c = (Collection<?>) v;
            byte[] out = new byte[c.size()];
            int i = 0;
            for (Object o : c) {
                if (i >= out.length) break;
                out[i++] = (byte) ((Number) o).intValue();
            }
            return out;
        }
        return null;
    }

    /** 跳过 JCE 头部控制字节，取第一段连续可读文本（\n 允许）。 */
    private static String decodeJceString(byte[] b) {
        String s = new String(b, StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder();
        boolean started = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            boolean ok = ch == '\n' || ch >= 0x20;
            if (!started) {
                if (ok) started = true;
                else continue;
            }
            if (started) {
                if (ok) sb.append(ch);
                else break;
            }
        }
        String r = sb.toString().trim();
        // JCE 长度字节偶尔被解码成可见 ASCII（< $ 等）或 U+FFFD，剥掉
        while (r.length() > 1
                && (r.charAt(0) == '\uFFFD'
                || (r.charAt(0) < 0x80 && r.charAt(1) >= 0x2000))) {
            r = r.substring(1);
        }
        return r.trim();
    }

    private String describeFeed(Object singleFeed) {
        if (singleFeed == null) return "(null)";
        try {
            Object map = readField(singleFeed, "singlefeed");
            if (map instanceof Map) {
                Map<?, ?> m = (Map<?, ?>) map;
                StringBuilder sb = new StringBuilder("feeds:");
                int i = 0;
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    if (i++ >= 3) break;
                    Object v = e.getValue();
                    sb.append(" [key=").append(e.getKey())
                            .append(" val=").append(v == null ? "null" : v.getClass().getSimpleName())
                            .append("]");
                }
                return sb.toString();
            }
            return singleFeed.getClass().getSimpleName() + " fields="
                    + singleFeed.getClass().getDeclaredFields().length;
        } catch (Throwable t) {
            return "(describe error)";
        }
    }

    /**
     * 汇总：{@code qzone_mood} 只放「最近更新的那个 QQ」的说说 + root.uin
     * （以前把所有 QQ 的说说混在一起 → 面板 8 条、账户页 6 条对不上）；
     * qzone_accounts 仍列全部已存 QQ。
     */
    private void rebuildAggregate() {
        try {
            File dir = qqxwDir();
            File[] files = dir == null ? null : dir.listFiles();
            JSONArray accounts = new JSONArray();
            JSONArray bestItems = null;
            JSONArray bestExtra = null;
            long bestAt = -1L;
            String bestUin = "";
            if (files != null) {
                for (File f : files) {
                    String name = f.getName();
                    if (!name.startsWith("qzone_mood_") || !name.endsWith(".json")) continue;
                    String uin = name.substring("qzone_mood_".length(), name.length() - ".json".length());
                    if (!uin.matches("\\d{5,12}")) continue;
                    try {
                        String text = readText(f);
                        if (text == null) continue;
                        JSONObject root = new JSONObject(text);
                        JSONArray items = root.optJSONArray("items");
                        JSONArray extra = root.optJSONArray("extraItems");
                        // 条数 = feed 协议的 items + taotao CGI 补的 extraItems
                        int count = (items == null ? 0 : items.length())
                                + (extra == null ? 0 : extra.length());
                        long at = root.optLong("updatedAt", root.optLong("capturedAt", 0L));
                        JSONObject acc = new JSONObject();
                        acc.put("title", uin + " · " + count + "条");
                        acc.put("uin", uin);
                        acc.put("count", count);
                        acc.put("updatedAt", at);
                        accounts.put(acc);
                        if (at > bestAt) {
                            bestAt = at;
                            bestItems = items;
                            bestExtra = extra;
                            bestUin = uin;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            JSONArray agg = new JSONArray();
            if (bestItems != null) {
                for (int i = 0; i < bestItems.length(); i++) {
                    JSONObject o = bestItems.optJSONObject(i);
                    if (o == null) continue;
                    if (!o.has("uin")) o.put("uin", bestUin);
                    String sub = o.optString("sub", "");
                    o.put("sub", sub.isEmpty() ? ("QQ " + bestUin) : (bestUin + " · " + sub));
                    agg.put(o);
                }
            }
            // taotao CGI 补的 extraItems 也进汇总，面板「N 条」才和详情页 total 对齐
            if (bestExtra != null) {
                for (int i = 0; i < bestExtra.length(); i++) {
                    JSONObject o = bestExtra.optJSONObject(i);
                    if (o == null) continue;
                    if (!o.has("uin")) o.put("uin", bestUin);
                    String sub = o.optString("sub", "");
                    o.put("sub", sub.isEmpty() ? ("QQ " + bestUin) : (bestUin + " · " + sub));
                    agg.put(o);
                }
            }
            JSONObject g = new JSONObject();
            // 壳的「(me)」读的是 qzone_mood.json 的 uin 字段 → 必须是真实登录号 selfUin()。
            // 以前写 bestUin（updatedAt 最新的那个 uin）→ 抓谁谁就变「我」。
            String meUin = selfUin();
            g.put("uin", meUin.isEmpty() ? bestUin : meUin);
            g.put("count", agg.length());
            g.put("items", agg);
            postPutData("qzone_mood", g.toString());
        } catch (Throwable t) {
            ctx.log("rebuildAggregate error: " + t);
        }
    }

    private static String readText(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                byte[] buf = new byte[(int) f.length()];
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n < 0) break;
                    off += n;
                }
                return new String(buf, 0, off, StandardCharsets.UTF_8);
            } finally {
                try { in.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private File qqxwDir() {
        File base = ctx.filesDir();
        if (base == null) return new File("/sdcard/qqxw/data");
        return new File(base, "qqxw");
    }

    private void saveStore(long uin, String text) {
        writeStore("qzone_mood_" + uin + ".json", text);
    }

    private void writeStore(String name, String text) {
        try {
            File dir = qqxwDir();
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, name);
            File tmp = new File(dir, f.getName() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            } finally {
                try { out.close(); } catch (Throwable ignored) {}
            }
            if (!tmp.renameTo(f)) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                if (!tmp.renameTo(f)) {
                    FileOutputStream direct = new FileOutputStream(f);
                    try {
                        direct.write(text.getBytes(StandardCharsets.UTF_8));
                    } finally {
                        try { direct.close(); } catch (Throwable ignored) {}
                    }
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            }
            ctx.log("saved " + f.getAbsolutePath());
        } catch (Throwable t) {
            ctx.log("saveStore error: " + t);
        }
    }

    // ------------------------------------------------------------ publisher (IPC off lock)

    private void setProgress(final String s) {
        postConfig("_progress", s);
    }

    private void postConfig(final String k, final String v) {
        Handler h = pub;
        if (h == null) return;
        h.post(new Runnable() {
            @Override public void run() {
                try { ctx.setConfig(k, v); } catch (Throwable ignored) {}
            }
        });
    }

    private void postPutData(final String k, final String v) {
        Handler h = pub;
        if (h == null) return;
        h.post(new Runnable() {
            @Override public void run() {
                try { ctx.putData(k, v); } catch (Throwable ignored) {}
            }
        });
    }

    // ------------------------------------------------------------ reflective dump

    private JSONObject safeObject(Object o) {
        try {
            Object v = dumpValue(o, MAX_DEPTH, new IdentityHashMap<Object, Boolean>());
            if (v instanceof JSONObject) return (JSONObject) v;
            if (v instanceof JSONArray) {
                JSONObject wrapper = new JSONObject();
                wrapper.put("list", v);
                return wrapper;
            }
            JSONObject wrapper = new JSONObject();
            wrapper.put("value", v == null ? JSONObject.NULL : v);
            return wrapper;
        } catch (Throwable t) {
            return null;
        }
    }

    private Object dumpValue(Object o, int depth, IdentityHashMap<Object, Boolean> seen) {
        if (o == null) return JSONObject.NULL;
        if (o instanceof String || o instanceof Boolean || o instanceof Number) return o;
        if (o instanceof Character) return String.valueOf(o);
        if (o instanceof Enum) return ((Enum<?>) o).name();
        if (depth <= 0) return String.valueOf(o);

        try {
            if (o instanceof Collection) {
                JSONArray a = new JSONArray();
                int i = 0;
                for (Object it : (Collection<?>) o) {
                    if (i++ >= MAX_ITEMS) break;
                    a.put(dumpValue(it, depth - 1, seen));
                }
                return a;
            }
            if (o.getClass().isArray()) {
                JSONArray a = new JSONArray();
                int len = Array.getLength(o);
                for (int i = 0; i < len && i < MAX_ITEMS; i++) {
                    a.put(dumpValue(Array.get(o, i), depth - 1, seen));
                }
                return a;
            }
            if (o instanceof Map) {
                JSONObject j = new JSONObject();
                int i = 0;
                for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                    if (i++ >= MAX_ITEMS) break;
                    j.put(String.valueOf(e.getKey()), dumpValue(e.getValue(), depth - 1, seen));
                }
                return j;
            }
            if (seen.containsKey(o)) return "(cycle)";
            seen.put(o, Boolean.TRUE);

            JSONObject j = new JSONObject();
            Class<?> c = o.getClass();
            while (c != null && c != Object.class) {
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    String fn = f.getName();
                    if ("$redirector_".equals(fn)) continue;
                    try {
                        f.setAccessible(true);
                        Object v = f.get(o);
                        j.put(fn, dumpValue(v, depth - 1, seen));
                    } catch (Throwable ignored) {
                    }
                }
                c = c.getSuperclass();
            }
            seen.remove(o);
            return j;
        } catch (Throwable t) {
            return String.valueOf(o);
        }
    }

    // ------------------------------------------------------------ util

    private static Field findField(Class<?> c, String name) {
        while (c != null) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static Object readField(Object o, String name) {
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

    private static long toLong(Object o) {
        if (o instanceof Number) return ((Number) o).longValue();
        try { return Long.parseLong(String.valueOf(o)); } catch (Throwable t) { return 0L; }
    }

    /** QZoneIntent.d (QZoneTask) → mRequest。取不到返回 null。 */
    private static Object requestOfIntent(Object intent) {
        if (intent == null) return null;
        try {
            Object task = readField(intent, "d");
            if (task == null) return null;
            return readField(task, "mRequest");
        } catch (Throwable t) {
            return null;
        }
    }

    /** 无参方法调用，返回 String（null → "null"，失败 → "?"）。 */
    private static String callNoArg(Object o, String name) {
        Object v = invokeNoArgRaw(o, name);
        if (v == null) return "null";
        if (v instanceof String) return (String) v;
        return String.valueOf(v);
    }

    /** 无参方法调用，返回原始值（供 byte[] 等强转）。失败返回 null。 */
    private static Object invokeNoArgRaw(Object o, String name) {
        if (o == null) return null;
        Class<?> c = o.getClass();
        while (c != null && c != Object.class) {
            try {
                Method m = c.getDeclaredMethod(name);
                m.setAccessible(true);
                return m.invoke(o);
            } catch (NoSuchMethodException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    /** 无参方法调用，只用于日志诊断：找不到 / 出错都返回 "?"。 */
    private static String invokeNoArg(Object o, String name) {
        if (o == null) return "?";
        Class<?> c = o.getClass();
        while (c != null && c != Object.class) {
            try {
                Method m = c.getDeclaredMethod(name);
                m.setAccessible(true);
                Object r = m.invoke(o);
                return r == null ? "null" : String.valueOf(r);
            } catch (NoSuchMethodException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return "err(" + t.getClass().getSimpleName() + ")";
            }
        }
        return "?";
    }
}