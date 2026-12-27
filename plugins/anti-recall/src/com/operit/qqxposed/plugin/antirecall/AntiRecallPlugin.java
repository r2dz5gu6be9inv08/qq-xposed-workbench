package com.operit.qqxposed.plugin.antirecall;

import android.os.Parcel;
import android.os.Parcelable;

import com.operit.qqxposed.api.PluginContext;
import com.operit.qqxposed.api.QqPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 防撤回插件（QQ 9.3.95 / NT 内核）。
 *
 * 思路：
 *  - 在 IQQNTWrapperSession$CppProxy.onMsfPush 入口解析收到的 push proto；
 *    识别到撤回（C2C 528/138、群 732/17、InfoSyncPush 群同步）时把 cmd 置空，
 *    使 native 内核不再处理这次撤回。
 *  - 之后通过 IKernelMsgService.getSingleMsg 查原消息：
 *      查到  -> “成功拦截”模板
 *      查不到 -> “未成功拦截”模板
 *    并用 addLocalJsonGrayTipMsg 写入一条本地灰条提示。
 *  - 同时兜底 hook 旧版 MessageFacade 的 handleRevokedNotifyAndNotify(ArrayList, boolean)，
 *    拿到撤回列表后清空，阻止旧链路处理。
 *
 * 配置（工作台插件面板）：
 *  tpl_ok   / tpl_fail 两个模板，占位符 ${name} ${seq} ${uin}；
 *  未写 ${name} 时，模板中第一个 “xxx” 会被替换为昵称。
 */
public final class AntiRecallPlugin implements QqPlugin {

    public static final String ID = "anti-recall";

    static final String DEF_OK = "${name}试图撤回一条消息 [ seq =${shmsgseq} ]";
    static final String DEF_FAIL = "${name}撤回了一条消息 [ seq =${shmsgseq} ]";

    private PluginContext ctx;
    private ClassLoader cl;
    private boolean mainProcess;
    private ExecutorService exec;
    private ScheduledExecutorService scheduler;

    private final Map<String, Long> recentKeys = new LinkedHashMap<String, Long>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Long> e) {
            return size() > 512;
        }
    };

    private Object relationImpl;
    private Method mUidFromUin;
    private Method mUinFromUid;

    @Override public String id() { return ID; }

    @Override public void onLoad(PluginContext context) {
        this.ctx = context;
        this.cl = context.hostClassLoader();
        this.mainProcess = "com.tencent.mobileqq".equals(context.processName());
        ThreadFactory tf = new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "qxw-antirecall");
                t.setDaemon(true);
                return t;
            }
        };
        this.exec = Executors.newSingleThreadExecutor(tf);
        this.scheduler = Executors.newSingleThreadScheduledExecutor(tf);

        context.log("anti-recall loading, proc=" + context.processName());
        try {
            hookMsfPush();
        } catch (Throwable t) {
            context.log("hookMsfPush fail: " + t);
        }
        try {
            hookLegacyFacade();
        } catch (Throwable t) {
            context.log("hookLegacyFacade fail: " + t);
        }
    }

    // ---------------------------------------------------------------------
    // Hook 1: NT push 入口
    // ---------------------------------------------------------------------

    private void hookMsfPush() {
        Class<?> cpp;
        try {
            cpp = Class.forName("com.tencent.qqnt.kernel.nativeinterface.IQQNTWrapperSession$CppProxy", false, cl);
        } catch (Throwable t) {
            ctx.log("IQQNTWrapperSession$CppProxy not found: " + t);
            return;
        }
        Method target = null;
        for (Method m : cpp.getDeclaredMethods()) {
            if ("onMsfPush".equals(m.getName())
                    && (m.getParameterCount() == 2 || m.getParameterCount() == 3)) {
                target = m;
                break;
            }
        }
        if (target == null) {
            ctx.log("onMsfPush not found");
            return;
        }
        ctx.log("hooking onMsfPush, params=" + target.getParameterCount());
        ctx.hook(cpp.getName(), "onMsfPush", target.getParameterTypes(), new PluginContext.Hook() {
            @Override public void before(PluginContext.HookParam p) {
                try {
                    Object[] args = p.args();
                    if (args == null || args.length < 2) return;
                    if (!(args[0] instanceof String) || !(args[1] instanceof byte[])) return;
                    String cmd = (String) args[0];
                    byte[] data = (byte[]) args[1];
                    logCmdOnce(cmd, data);
                    List<Recall> recalls = parsePush(cmd, data);
                    if (recalls.isEmpty()) return;
                    // 改写参数 + 跳过原方法：native 内核完全收不到这条撤回 push
                    args[0] = "";
                    args[1] = new byte[0];
                    p.setArgs(args);
                    p.setResult(null);
                    ctx.log("blocked push " + cmd + " items=" + recalls.size());
                    for (Recall r : recalls) schedule(r);
                } catch (Throwable t) {
                    ctx.log("onMsfPush before err: " + t);
                }
            }
        });
    }

    // 诊断：记录主进程见过的 push cmd / MsgPush 的 type-sub 组合（各只记一次，最多 64 条）
    private final java.util.Set<String> seenCmds =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    private final java.util.Set<Integer> seenTypes =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<Integer, Boolean>());

    private void logCmdOnce(String cmd, byte[] data) {
        try {
            if (seenCmds.size() < 64 && seenCmds.add(cmd)) {
                ctx.log("push cmd=" + cmd + " len=" + (data == null ? -1 : data.length));
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------------
    // Hook 2: 旧版 MessageFacade 撤回通知（兜底）
    // ---------------------------------------------------------------------

    private void hookLegacyFacade() {
        String[] classes = {
                "com.tencent.mobileqq.app.message.QQMessageFacade",
                "com.tencent.imcore.message.QQMessageFacade",
                "com.tencent.mobileqq.msg.api.impl.MessageFacadeImpl"
        };
        for (String name : classes) {
            Class<?> k;
            try {
                k = Class.forName(name, false, cl);
            } catch (Throwable t) {
                continue;
            }
            Method target = null;
            for (Method m : k.getDeclaredMethods()) {
                if (m.getReturnType() != void.class || m.getParameterCount() != 2) continue;
                if (!m.getParameterTypes()[0].equals(ArrayList.class)) continue;
                if (m.getParameterTypes()[1] != boolean.class) continue;
                if (name.endsWith("MessageFacadeImpl")
                        && !"handleRevokedNotifyAndNotify".equals(m.getName())) continue;
                target = m;
                break;
            }
            if (target == null) continue;
            ctx.log("hooking legacy " + name + "#" + target.getName());
            ctx.hook(name, target.getName(), target.getParameterTypes(),
                    new PluginContext.Hook() {
                        @Override public void before(PluginContext.HookParam p) {
                            try {
                                Object[] args = p.args();
                                if (args == null || args.length < 1) return;
                                if (!(args[0] instanceof List)) return;
                                List list = (List) args[0];
                                if (list.isEmpty()) { p.setResult(null); return; } // 空列表也跳过原方法
                                List<Recall> recalls = extractLegacy(list);
                                list.clear();
                                if (!recalls.isEmpty()) {
                                    ctx.log("legacy recall cleared items=" + recalls.size());
                                    for (Recall r : recalls) schedule(r);
                                }
                                p.setResult(null);
                            } catch (Throwable t) {
                                ctx.log("legacy before err: " + t);
                            }
                        }
                    });
            break; // 只挂找到的第一个
        }
    }

    private List<Recall> extractLegacy(List list) {
        List<Recall> out = new ArrayList<Recall>();
        String selfUin = getSelfAccount();
        for (Object o : list) {
            try {
                if (!(o instanceof Parcelable)) continue;
                Parcel p = Parcel.obtain();
                int istroop; long shmsgseq; String friendUin, sendUin, authorUin = null;
                long msgUid, time;
                try {
                    ((Parcelable) o).writeToParcel(p, 0);
                    p.setDataPosition(0);
                    istroop = p.readInt();
                    shmsgseq = p.readLong();
                    friendUin = p.readString();
                    sendUin = p.readString();
                    msgUid = p.readLong();
                    time = p.readLong();
                    if (p.dataAvail() > 0) authorUin = p.readString();
                } finally {
                    p.recycle();
                }
                String fromUin = parseFromUin(o.toString());
                if (fromUin == null && sendUin != null) fromUin = sendUin;
                if (fromUin == null) continue;
                if (selfUin != null && selfUin.equals(fromUin)) continue; // 不拦自己的撤回

                Recall r = new Recall();
                r.source = "legacy";
                r.msgSeq = shmsgseq;
                r.msgUid = msgUid;
                r.timeSeconds = time;
                r.operatorUid = uidFromUin(fromUin);
                if (istroop == 1) {
                    r.chatType = 2;
                    r.peerUid = friendUin;
                    r.toUid = friendUin;
                    r.authorUid = authorUin != null ? uidFromUin(authorUin) : r.operatorUid;
                } else if (istroop == 0) {
                    r.chatType = 1;
                    String peerUin = (selfUin != null && selfUin.equals(friendUin)) ? fromUin : friendUin;
                    r.peerUid = uidFromUin(peerUin);
                    r.toUid = r.peerUid;
                    r.authorUid = r.operatorUid;
                } else {
                    continue;
                }
                if (r.msgSeq <= 0 || r.peerUid == null || r.peerUid.isEmpty()) continue;
                out.add(r);
            } catch (Throwable t) {
                ctx.log("legacy item err: " + t);
            }
        }
        return out;
    }

    private static String parseFromUin(String s) {
        if (s == null) return null;
        int i = s.indexOf("fromuin");
        if (i < 0) return null;
        int eq = s.indexOf('=', i);
        if (eq < 0) return null;
        int start = eq + 1;
        if (start < s.length() && s.charAt(start) == ' ') start++;
        int end = s.length();
        int c1 = s.indexOf(',', start);
        int c2 = s.indexOf(' ', start);
        if (c1 >= 0 && c1 < end) end = c1;
        if (c2 >= 0 && c2 < end) end = c2;
        if (end <= start) return null;
        String v = s.substring(start, end).trim();
        return ("null".equals(v) || "null,".equals(v) || v.isEmpty()) ? null : v;
    }

    // ---------------------------------------------------------------------
    // 撤回处理
    // ---------------------------------------------------------------------

    private static final class Recall {
        int chatType;           // 1 C2C, 2 GROUP
        String peerUid;
        String operatorUid;
        String authorUid;
        String toUid;
        long msgUid;
        long msgSeq;
        long msgClientSeq;
        long timeSeconds;
        long randomId;
        String source = "";
    }

    /**
     * 同一条撤回会被 QQ 反复推送：InfoSyncPush 被本插件吞掉（未交给 native → 无 ack）后，
     * 服务端约每 8 秒重发一次，实测同一 seq 6 分钟内重复 25 次。
     * 所以去重键不再带 operatorUid（各解析路径可能不一致），
     * 窗口从 3s 放大到 24h（LRU 512），同一条撤回只提示一次。
     */
    private static final long DEDUP_WINDOW_MS = 24L * 60L * 60L * 1000L;

    private void schedule(final Recall r) {
        if (r == null || r.msgSeq <= 0) return;
        String peerKey = (r.peerUid != null && !r.peerUid.isEmpty())
                ? r.peerUid
                : ((r.operatorUid == null ? "" : r.operatorUid) + ":" + (r.toUid == null ? "" : r.toUid));
        String key = r.chatType + "|" + peerKey + "|" + r.msgSeq;
        long now = System.currentTimeMillis();
        synchronized (recentKeys) {
            Long last = recentKeys.get(key);
            if (last != null && now - last < DEDUP_WINDOW_MS) return;
            recentKeys.put(key, now);
        }
        exec.execute(new Runnable() {
            @Override public void run() {
                processRecall(r);
            }
        });
    }

    private void processRecall(final Recall r) {
        try {
            String selfUid = getSelfUid();
            if (r.chatType == 1) {
                if (selfUid != null && selfUid.equals(r.operatorUid)) {
                    r.peerUid = r.toUid;
                } else {
                    r.peerUid = r.operatorUid;
                }
            }
            if (r.peerUid == null || r.peerUid.isEmpty()) {
                ctx.log("recall skipped: empty peer, seq=" + r.msgSeq);
                return;
            }
            Object kmsg = getKernelMsgService();
            if (kmsg == null) {
                ctx.log("recall skipped: no IKernelMsgService, seq=" + r.msgSeq);
                return;
            }
            Object contact = createContact(r.chatType, r.peerUid);
            if (contact == null) {
                ctx.log("recall skipped: no Contact, seq=" + r.msgSeq);
                return;
            }
            final Object fkmsg = kmsg;
            final Object fcontact = contact;
            final AtomicBoolean done = new AtomicBoolean(false);
            scheduler.schedule(new Runnable() {
                @Override public void run() {
                    deliver(r, fkmsg, fcontact, null, done);
                }
            }, 2500L, TimeUnit.MILLISECONDS);
            querySingle(r, kmsg, contact, new MsgResult() {
                @Override public void onResult(Object msgRecord) {
                    deliver(r, fkmsg, fcontact, msgRecord, done);
                }
            });
        } catch (Throwable t) {
            ctx.log("processRecall err seq=" + r.msgSeq + ": " + t);
        }
    }

    private interface MsgResult {
        void onResult(Object msgRecord);
    }

    private void deliver(Recall r, Object kmsg, Object contact, Object msgRecord, AtomicBoolean done) {
        if (!done.compareAndSet(false, true)) return;
        try {
            int msgType = asInt(invokeGetter(msgRecord, "getMsgType"), -1);
            int subType = asInt(invokeGetter(msgRecord, "getSubMsgType"), -1);
            if (msgObjectIsGrayTip(msgType, subType)) return; // QQ 自己已经插了灰条

            boolean ok = msgRecord != null;
            String selfUid = getSelfUid();
            String name = resolveName(r, selfUid, msgRecord);
            String tpl = getTemplate(ok);
            Map<String, String> ph = buildPlaceholders(r, selfUid, name, msgRecord);
            String text = render(tpl, ph);

            boolean added = addGrayTip(kmsg, contact, r.chatType == 1 ? 2021 : 2022, text);
            ctx.log("recall " + (ok ? "blocked" : "missed") + " seq=" + r.msgSeq
                    + " chat=" + r.chatType + " peer=" + r.peerUid
                    + " name=" + name + " tip=" + added + " text=" + text);
        } catch (Throwable t) {
            ctx.log("deliver err seq=" + r.msgSeq + ": " + t);
        }
    }

    private static boolean msgObjectIsGrayTip(int msgType, int subType) {
        return msgType == 5 && subType == 4;
    }

    private String getTemplate(boolean ok) {
        String key = ok ? "tpl_ok" : "tpl_fail";
        String def = ok ? DEF_OK : DEF_FAIL;
        String v = null;
        try {
            v = ctx.getConfig(key, def);
        } catch (Throwable ignored) {
        }
        if (v == null || v.length() == 0) return def;
        return v;
    }

    static String render(String tpl, Map<String, String> ph) {
        if (tpl == null) return "";
        String s = tpl;
        if (ph != null) {
            for (Map.Entry<String, String> e : ph.entrySet()) {
                s = s.replace("${" + e.getKey() + "}", e.getValue() == null ? "" : e.getValue());
            }
        }
        return s;
    }

    private Map<String, String> buildPlaceholders(Recall r, String selfUid, String name, Object rec) {
        Map<String, String> m = new HashMap<String, String>();
        String opUin = safeUinFromUid(r.operatorUid);
        String authorUin = safeUinFromUid(r.authorUid);
        String peerUin = r.chatType == 2 ? r.peerUid : safeUinFromUid(r.peerUid);
        int mt = asInt(invokeGetter(rec, "getMsgType"), -1);
        int st = asInt(invokeGetter(rec, "getSubMsgType"), -1);
        String fmtTime = "";
        try {
            if (r.timeSeconds > 0) {
                fmtTime = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
                        .format(new Date(r.timeSeconds * 1000L));
            }
        } catch (Throwable ignored) {
        }
        String msgText = msgRecordText(rec);
        String uniseq = "";
        if (rec != null) {
            Object v = invokeGetter(rec, "getMsgUid");
            if (v instanceof Number) uniseq = String.valueOf(((Number) v).longValue());
            else uniseq = String.valueOf(r.msgUid);
        }
        boolean isSelf = selfUid != null && selfUid.equals(r.operatorUid);
        boolean sameAuthor = r.operatorUid != null && r.operatorUid.equals(r.authorUid);

        m.put("name", nz(name));
        m.put("senderuin", nz(opUin));
        m.put("senderuid", nz(r.operatorUid));
        m.put("frienduin", nz(peerUin));
        m.put("peeruin", nz(peerUin));
        m.put("peeruid", nz(r.peerUid));
        m.put("chattype", String.valueOf(r.chatType));
        m.put("istroop", r.chatType == 2 ? "1" : "0");
        m.put("msgtype", mt < 0 ? "" : String.valueOf(mt));
        m.put("submsgtype", st < 0 ? "" : String.valueOf(st));
        m.put("readableMsgType", readableMsgType(mt));
        m.put("shmsgseq", String.valueOf(r.msgSeq));
        m.put("msgseq", String.valueOf(r.msgSeq));
        m.put("seq", String.valueOf(r.msgSeq));
        m.put("msgUid", String.valueOf(r.msgUid));
        m.put("msgid", String.valueOf(r.msgUid));
        m.put("time", String.valueOf(r.timeSeconds));
        m.put("formatTime", fmtTime);
        m.put("issend", isSelf ? "1" : "0");
        m.put("isread", "");
        m.put("extraflag", "");
        m.put("extStr", "");
        m.put("uniseq", uniseq);
        m.put("simpleName", rec == null ? "" : rec.getClass().getSimpleName());
        m.put("cseq", String.valueOf(r.msgClientSeq));
        m.put("randomid", String.valueOf(r.randomId));
        m.put("authoruin", nz(authorUin));
        m.put("authoruid", nz(r.authorUid));
        m.put("authorname", sameAuthor ? nz(name) : nz(authorUin));
        m.put("msg", nz(msgText));
        m.put("text", nz(msgText));
        return m;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private String msgRecordText(Object rec) {
        if (rec == null) return "";
        for (String n : new String[]{"getMsgContent", "getContent", "getText"}) {
            Object v = invokeGetter(rec, n);
            if (v instanceof String && !((String) v).isEmpty()) return (String) v;
        }
        try {
            Object els = invokeGetter(rec, "getElements");
            if (els instanceof List) {
                StringBuilder sb = new StringBuilder();
                for (Object e : (List) els) {
                    if (e == null) continue;
                    Object te = invokeGetter(e, "getTextElement");
                    if (te != null) {
                        Object c = invokeGetter(te, "getContent");
                        if (c instanceof String) sb.append((String) c);
                    }
                }
                return sb.toString();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String readableMsgType(int t) {
        switch (t) {
            case -1000: return "文本";
            case -1001: return "小视频";
            case -1012: return "加群消息";
            case -1034: return "好友签名卡片";
            case -1035: return "混合消息";
            case -1049: return "回复消息";
            case -2000: return "图片";
            case -2002: return "语音";
            case -2005: return "文件";
            case -2007: return "表情";
            case -2009: return "音视频通话";
            case -2011: return "卡片";
            case -5008: return "小程序";
            case -5012: return "戳一戳";
            case 1: return "文本";
            case 3: return "文件";
            case 5: return "灰条";
            case 6: return "语音";
            case 7: return "视频";
            case 8: return "合并转发";
            case 9: return "回复";
            case 10: return "红包";
            case 11: return "卡片";
            default: return t < 0 ? "" : String.valueOf(t);
        }
    }

    private String resolveName(Recall r, String selfUid, Object msgRecord) {
        if (selfUid != null && selfUid.equals(r.operatorUid)) return "你";
        if (msgRecord != null) {
            boolean sameAuthor = r.operatorUid != null && r.operatorUid.equals(r.authorUid);
            if (r.chatType == 1 || sameAuthor) {
                String n = msgRecordSenderName(msgRecord);
                if (n != null && !n.isEmpty()) return n;
            }
        }
        String uin = safeUinFromUid(r.operatorUid);
        if (uin != null && !uin.isEmpty()) return uin;
        if (r.chatType == 1) return "对方";
        if (r.operatorUid != null && !r.operatorUid.isEmpty()) return r.operatorUid;
        return "未知";
    }

    private String msgRecordSenderName(Object rec) {
        String[] names = {"getSendMemberName", "getSendRemarkName", "getSendNickName"};
        for (String n : names) {
            Object v = invokeGetter(rec, n);
            if (v instanceof String && !((String) v).isEmpty()) return (String) v;
        }
        Object uin = invokeGetter(rec, "getSenderUin");
        if (uin instanceof Number && ((Number) uin).longValue() > 0) {
            return String.valueOf(((Number) uin).longValue());
        }
        Object uid = invokeGetter(rec, "getSenderUid");
        return uid instanceof String ? (String) uid : "";
    }

    // ---------------------------------------------------------------------
    // NT kernel 接口（反射）
    // ---------------------------------------------------------------------

    private volatile Object cachedKmsg;

    private Object getKernelMsgService() {
        Object cached = cachedKmsg;
        if (cached != null) return cached;
        try {
            Object appRuntime = getAppRuntime();
            if (appRuntime == null) return null;
            Class<?> iksClass = Class.forName("com.tencent.qqnt.kernel.api.IKernelService", false, cl);
            Method getRuntimeService = findMethod(appRuntime.getClass(), "getRuntimeService", 2);
            if (getRuntimeService == null) return null;
            Object kernelService = getRuntimeService.invoke(appRuntime, iksClass, "");
            if (kernelService == null) return null;
            Object msgService = null;
            try {
                msgService = iksClass.getMethod("getMsgService").invoke(kernelService);
            } catch (Throwable t) {
                Method m = findMethodReturning(kernelService.getClass(), "com.tencent.qqnt.kernel.nativeinterface.IKernelMsgService");
                if (m != null) msgService = m.invoke(kernelService);
            }
            if (msgService == null) return null;
            Object kmsg = null;
            try {
                kmsg = msgService.getClass().getMethod("getService").invoke(msgService);
            } catch (Throwable ignored) {
            }
            if (kmsg == null) {
                Method m = findMethodReturning(msgService.getClass(), "com.tencent.qqnt.kernel.nativeinterface.IKernelMsgService");
                if (m != null) kmsg = m.invoke(msgService);
            }
            if (kmsg != null) {
                cachedKmsg = kmsg;
                return kmsg;
            }
        } catch (Throwable t) {
            ctx.log("getKernelMsgService err: " + t);
        }
        return null;
    }

    private Object createContact(int chatType, String peerUid) {
        String[] names = {
                "com.tencent.qqnt.kernel.nativeinterface.Contact",
                "com.tencent.qqnt.kernelpublic.nativeinterface.Contact"
        };
        for (String name : names) {
            try {
                Class<?> k = Class.forName(name, false, cl);
                for (Constructor<?> c : k.getDeclaredConstructors()) {
                    Class<?>[] p = c.getParameterTypes();
                    if (p.length == 3 && p[0] == int.class && p[1] == String.class && p[2] == String.class) {
                        c.setAccessible(true);
                        return c.newInstance(chatType, peerUid, "");
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private void querySingle(Recall r, Object kmsg, Object contact, final MsgResult cb) {
        try {
            Class<?> kmi = Class.forName("com.tencent.qqnt.kernel.nativeinterface.IKernelMsgService", false, cl);
            Method target = null;
            for (Method m : kmi.getMethods()) {
                if ("getSingleMsg".equals(m.getName()) && m.getParameterCount() == 3) {
                    target = m;
                    break;
                }
            }
            if (target == null) {
                ctx.log("getSingleMsg not found");
                cb.onResult(null);
                return;
            }
            Class<?> iface = target.getParameterTypes()[2];
            Object proxy = Proxy.newProxyInstance(
                    iface.getClassLoader() != null ? iface.getClassLoader() : cl,
                    new Class<?>[]{iface}, new InvocationHandler() {
                        @Override public Object invoke(Object p, Method method, Object[] a) {
                            if ("onResult".equals(method.getName())) {
                                Object msg = null;
                                if (a != null) {
                                    for (Object x : a) {
                                        if (x instanceof List && !((List) x).isEmpty()) {
                                            msg = ((List) x).get(0);
                                            break;
                                        }
                                    }
                                }
                                cb.onResult(msg);
                                return null;
                            }
                            return defaultReturn(method.getReturnType(), p);
                        }
                    });
            target.invoke(kmsg, contact, r.msgSeq, proxy);
        } catch (Throwable t) {
            ctx.log("getSingleMsg err seq=" + r.msgSeq + ": " + t);
            cb.onResult(null);
        }
    }

    private boolean addGrayTip(Object kmsg, Object contact, int busiId, String text) {
        try {
            Object element = createJsonGrayElement(busiId, text);
            if (element == null) {
                ctx.log("createJsonGrayElement failed");
                return false;
            }
            Class<?> kmi = Class.forName("com.tencent.qqnt.kernel.nativeinterface.IKernelMsgService", false, cl);
            Method target = null;
            for (Method m : kmi.getMethods()) {
                if ("addLocalJsonGrayTipMsg".equals(m.getName()) && m.getParameterCount() == 5) {
                    target = m;
                    break;
                }
            }
            if (target == null) {
                ctx.log("addLocalJsonGrayTipMsg not found");
                return false;
            }
            Class<?> iface = target.getParameterTypes()[4];
            Object proxy = Proxy.newProxyInstance(
                    iface.getClassLoader() != null ? iface.getClassLoader() : cl,
                    new Class<?>[]{iface}, new InvocationHandler() {
                        @Override public Object invoke(Object p, Method method, Object[] a) {
                            if ("onResult".equals(method.getName())) {
                                ctx.log("addGrayTip result args=" + Arrays.toString(a));
                                return null;
                            }
                            return defaultReturn(method.getReturnType(), p);
                        }
                    });
            target.invoke(kmsg, contact, element, Boolean.TRUE, Boolean.TRUE, proxy);
            return true;
        } catch (Throwable t) {
            ctx.log("addGrayTip err: " + t);
            return false;
        }
    }

    private Object createJsonGrayElement(int busiId, String text) throws Exception {
        JSONObject root = new JSONObject();
        root.put("align", "center");
        JSONArray items = new JSONArray();
        JSONObject it = new JSONObject();
        it.put("txt", text);
        it.put("type", "nor");
        items.put(it);
        root.put("items", items);
        String json = root.toString();

        String[] names = {
                "com.tencent.qqnt.kernel.nativeinterface.JsonGrayElement",
                "com.tencent.qqnt.kernelpublic.nativeinterface.JsonGrayElement"
        };
        for (String name : names) {
            try {
                Class<?> k = Class.forName(name, false, cl);
                for (Constructor<?> c : k.getDeclaredConstructors()) {
                    Class<?>[] p = c.getParameterTypes();
                    if (p.length == 5 && p[0] == long.class && p[1] == String.class
                            && p[2] == String.class && p[3] == boolean.class) {
                        c.setAccessible(true);
                        return c.newInstance((long) busiId, json, text, false, null);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    // ---------------------------------------------------------------------
    // 基础反射 / 账号 / uid 工具
    // ---------------------------------------------------------------------

    private Object getAppRuntime() {
        try {
            Class<?> mq = Class.forName("mqq.app.MobileQQ", false, cl);
            Field sf = mq.getDeclaredField("sMobileQQ");
            sf.setAccessible(true);
            Object s = sf.get(null);
            if (s == null) return null;
            Field f = mq.getDeclaredField("mAppRuntime");
            f.setAccessible(true);
            return f.get(s);
        } catch (Throwable t) {
            return null;
        }
    }

    private String getSelfAccount() {
        try {
            Object app = getAppRuntime();
            if (app == null) return null;
            Method m = findMethod(app.getClass(), "getAccount", 0);
            if (m == null) return null;
            Object v = m.invoke(app);
            return v instanceof String ? (String) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private void ensureRelation() throws Exception {
        if (relationImpl != null) return;
        Class<?> api = Class.forName("com.tencent.relation.common.api.IRelationNTUinAndUidApi", false, cl);
        Class<?> qroute = Class.forName("com.tencent.mobileqq.qroute.QRoute", false, cl);
        Object impl = qroute.getMethod("api", Class.class).invoke(null, api);
        mUidFromUin = api.getMethod("getUidFromUin", String.class);
        mUinFromUid = api.getMethod("getUinFromUid", String.class);
        relationImpl = impl;
    }

    private String getSelfUid() {
        String acc = getSelfAccount();
        if (acc == null) return null;
        return uidFromUin(acc);
    }

    private String uidFromUin(String uin) {
        if (uin == null || uin.isEmpty()) return null;
        try {
            ensureRelation();
            Object v = mUidFromUin.invoke(relationImpl, uin);
            return v instanceof String ? (String) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private String safeUinFromUid(String uid) {
        if (uid == null || uid.isEmpty()) return null;
        try {
            ensureRelation();
            Object v = mUinFromUid.invoke(relationImpl, uid);
            return v instanceof String ? (String) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Method findMethod(Class<?> k, String name, int count) {
        Class<?> c = k;
        while (c != null && c != Object.class) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == count) {
                    m.setAccessible(true);
                    return m;
                }
            }
            c = c.getSuperclass();
        }
        for (Method m : k.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == count) return m;
        }
        return null;
    }

    private static Method findMethodReturning(Class<?> k, String returnTypeName) {
        try {
            for (Method m : k.getMethods()) {
                if (m.getReturnType().getName().equals(returnTypeName)) return m;
            }
            for (Method m : k.getDeclaredMethods()) {
                if (m.getReturnType().getName().equals(returnTypeName)) {
                    m.setAccessible(true);
                    return m;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object invokeGetter(Object obj, String name) {
        if (obj == null) return null;
        Class<?> c = obj.getClass();
        while (c != null && c != Object.class) {
            try {
                Method m = c.getDeclaredMethod(name);
                m.setAccessible(true);
                return m.invoke(obj);
            } catch (NoSuchMethodException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        try {
            return obj.getClass().getMethod(name).invoke(obj);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int asInt(Object o, int def) {
        if (o instanceof Number) return ((Number) o).intValue();
        if (o instanceof String) {
            try { return Integer.parseInt((String) o); } catch (Throwable ignored) {}
        }
        return def;
    }

    private static Object defaultReturn(Class<?> rt, Object proxy) {
        if (rt == void.class) return null;
        if (rt == boolean.class) return Boolean.FALSE;
        if (rt == int.class) return 0;
        if (rt == long.class) return 0L;
        if (rt == short.class) return (short) 0;
        if (rt == byte.class) return (byte) 0;
        if (rt == float.class) return 0f;
        if (rt == double.class) return 0d;
        if (rt == char.class) return '\0';
        if (rt == String.class) return "";
        return null;
    }

    // ---------------------------------------------------------------------
    // 极简 proto 解码（仅解析撤回相关字段）
    // ---------------------------------------------------------------------

    private static final class Pf {
        int no;
        int wire;
        long varint;
        byte[] bytes;
        String str() {
            return bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static final class Cursor {
        final byte[] b;
        int p;
        final int end;
        Cursor(byte[] b, int p, int end) { this.b = b; this.p = p; this.end = end; }
        long varint() {
            long result = 0;
            int shift = 0;
            while (true) {
                if (p >= end) throw new IllegalArgumentException("proto eof");
                int v = b[p++] & 0xff;
                result |= (long) (v & 0x7f) << shift;
                if ((v & 0x80) == 0) break;
                shift += 7;
                if (shift > 63) throw new IllegalArgumentException("proto varint too long");
            }
            return result;
        }
    }

    static List<Pf> parseFields(byte[] d) {
        List<Pf> out = new ArrayList<Pf>();
        if (d == null || d.length == 0) return out;
        int p = 0;
        while (p < d.length) {
            try {
                Cursor c = new Cursor(d, p, d.length);
                long tag = c.varint();
                int no = (int) (tag >>> 3);
                int wire = (int) (tag & 7);
                if (no <= 0) break;
                Pf f = new Pf();
                f.no = no;
                f.wire = wire;
                if (wire == 0) {
                    f.varint = c.varint();
                } else if (wire == 1) {
                    if (c.p + 8 > c.end) break;
                    c.p += 8;
                } else if (wire == 2) {
                    long len = c.varint();
                    if (len < 0 || len > c.end - c.p) break;
                    f.bytes = Arrays.copyOfRange(d, c.p, c.p + (int) len);
                    c.p += (int) len;
                } else if (wire == 5) {
                    if (c.p + 4 > c.end) break;
                    c.p += 4;
                } else {
                    break;
                }
                out.add(f);
                p = c.p;
            } catch (Throwable t) {
                break;
            }
        }
        return out;
    }

    private static Pf first(List<Pf> l, int no) {
        for (Pf f : l) if (f.no == no) return f;
        return null;
    }

    private static byte[] bs(List<Pf> l, int no) {
        Pf f = first(l, no);
        return f == null ? null : f.bytes;
    }

    private static String str(List<Pf> l, int no) {
        Pf f = first(l, no);
        return f == null || f.bytes == null ? "" : f.str();
    }

    private static long vnum(List<Pf> l, int no, long def) {
        Pf f = first(l, no);
        return f == null ? def : f.varint;
    }

    private List<Recall> parsePush(String cmd, byte[] data) {
        List<Recall> out = new ArrayList<Recall>();
        try {
            if ("trpc.msg.olpush.OlPushService.MsgPush".equals(cmd)) {
                parseMsgPush(data, out);
            } else if ("trpc.msg.register_proxy.RegisterProxy.InfoSyncPush".equals(cmd)) {
                parseInfoSyncPush(data, out);
            }
        } catch (Throwable t) {
            ctx.log("parsePush err: " + t);
        }
        return out;
    }

    private void parseMsgPush(byte[] data, List<Recall> out) {
        List<Pf> top = parseFields(data);
        byte[] msgB = bs(top, 1);
        if (msgB == null) return;
        List<Pf> msg = parseFields(msgB);
        byte[] chB = bs(msg, 2);
        byte[] bodyB = bs(msg, 3);
        if (chB == null || bodyB == null) return;
        List<Pf> ch = parseFields(chB);
        int type = (int) vnum(ch, 1, 0);
        int sub = (int) vnum(ch, 2, 0);
        try {
            if (seenTypes.size() < 64) {
                int k = type * 100000 + sub;
                if (seenTypes.add(k)) ctx.log("msgpush type=" + type + " sub=" + sub + " len=" + data.length);
            }
        } catch (Throwable ignored) {
        }
        if (!((type == 528 && sub == 138) || (type == 732 && sub == 17))) return;
        List<Pf> body = parseFields(bodyB);
        byte[] content = bs(body, 2);
        if (content == null) {
            ctx.log("recall push without content type=" + type + " sub=" + sub);
            return;
        }
        int before = out.size();
        if (type == 528) parseC2CRecall(content, out);
        else parseGroupRecall(content, null, out);
        if (out.size() == before) {
            ctx.log("recall push parsed empty type=" + type + " sub=" + sub + " contentLen=" + content.length);
        }
    }

    private void parseC2CRecall(byte[] content, List<Recall> out) {
        List<Pf> c = parseFields(content);
        for (Pf f : c) {
            if (f.no != 1 || f.bytes == null) continue;
            List<Pf> mi = parseFields(f.bytes);
            Recall r = new Recall();
            r.chatType = 1;
            r.source = "c2c";
            r.operatorUid = str(mi, 1);
            r.toUid = str(mi, 2);
            r.msgClientSeq = vnum(mi, 3, 0);
            r.msgUid = vnum(mi, 4, 0);
            r.timeSeconds = vnum(mi, 5, 0);
            r.randomId = vnum(mi, 6, 0);
            r.msgSeq = vnum(mi, 20, 0);
            r.authorUid = r.operatorUid;
            if (r.msgSeq > 0 && !r.operatorUid.isEmpty()) out.add(r);
        }
    }

    private void parseGroupRecall(byte[] content, String groupOverride, List<Recall> out) {
        if (content.length < 8) return;
        byte[] trimmed = Arrays.copyOfRange(content, 7, content.length);
        List<Pf> g = parseFields(trimmed);
        int op = (int) vnum(g, 1, 0);
        if (op != 7) return;
        long groupCode = vnum(g, 4, 0);
        String peer;
        if (groupCode != 0) peer = String.valueOf(groupCode);
        else if (groupOverride != null && !groupOverride.isEmpty()) peer = groupOverride;
        else return;
        byte[] mrB = bs(g, 11);
        if (mrB == null) return;
        List<Pf> mr = parseFields(mrB);
        String operatorUid = str(mr, 1);
        for (Pf f : mr) {
            if (f.no != 3 || f.bytes == null) continue;
            List<Pf> mi = parseFields(f.bytes);
            Recall r = new Recall();
            r.chatType = 2;
            r.source = "group";
            r.peerUid = peer;
            r.toUid = peer;
            r.operatorUid = operatorUid;
            r.msgSeq = vnum(mi, 1, 0);
            r.timeSeconds = vnum(mi, 2, 0);
            r.randomId = vnum(mi, 3, 0);
            r.authorUid = str(mi, 6);
            if (r.msgSeq > 0) out.add(r);
        }
    }

    private void parseInfoSyncPush(byte[] data, List<Recall> out) {
        List<Pf> top = parseFields(data);
        byte[] syncB = bs(top, 8);
        if (syncB == null) return;
        List<Pf> sync = parseFields(syncB);
        for (Pf f : sync) {
            if (f.no != 4 || f.bytes == null) continue;
            List<Pf> body = parseFields(f.bytes);
            String peerUid = str(body, 2);
            if (peerUid.isEmpty()) continue;
            try { if (Long.parseLong(peerUid) == 0) continue; } catch (Throwable t) { continue; }
            for (Pf mf : body) {
                if (mf.no != 8 || mf.bytes == null) continue;
                List<Pf> msg = parseFields(mf.bytes);
                byte[] chB = bs(msg, 2);
                byte[] bodyB = bs(msg, 3);
                if (chB == null || bodyB == null) continue;
                List<Pf> ch = parseFields(chB);
                int type = (int) vnum(ch, 1, 0);
                int sub = (int) vnum(ch, 2, 0);
                if (type != 732 || sub != 17) continue;
                List<Pf> mb = parseFields(bodyB);
                byte[] content = bs(mb, 2);
                if (content != null) parseGroupRecall(content, peerUid, out);
            }
        }
    }
}