package com.operit.qqxposed.plugin.ttsread;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.operit.qqxposed.api.PluginContext;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 「#tts 发送语音」：输入 #tts↵文本 → 长按发送 → 弹窗（可试听）→ TTS 合成 → silk → QQ 语音消息。
 *
 * QQ 9.3.95（NT）链路：
 *  - 会话：ChatPie 的 AIOParam → AIOSession → AIOContact(d=chatType,e=peerUid,f=guildId)
 *  - 发送：com.tencent.qqnt.msg.f.f() → com.tencent.qqnt.kernel.api.ag
 *          generateMsgUniqueId(chatType) → sendMsg(id, Contact, ArrayList<MsgElement>,
 *          HashMap, IOperateCallback)
 *  - 消息体：优先走 QQ 自己的 IMsgUtilApi.createPttElement(origPath, durationMs[, audioData])
 *    —— 内部 getRichMediaFilePathForMobileQQSend + 拷贝 silk 到 QQ 富媒体目录，
 *    并把 PttElement.filePath 设成那个路径；手搓 PttElement 指向 cacheDir 会让本端气泡空白、
 *    点不了播放（对端正常）。
 *    duration 传毫秒，QQ 内部 roundToInt(ms/1000) 取秒 → 传 ceil(实际秒)*1000，
 *    否则 floor 秒数会让语音末尾几个字被切。
 *  - 兜底：手搓 PttElement（字段同 QQ createPttElement）。
 */
final class TtsSender {

    private final PluginContext ctx;
    private final ClassLoader cl;
    private final TtsPlayer player;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** 当前会话 AIOParam（由 TtsReadPlugin 在 ChatPie 创建后回填）。 */
    private volatile Object aioParam;
    private volatile boolean sending;

    TtsSender(PluginContext ctx, ClassLoader cl, TtsPlayer player) {
        this.ctx = ctx;
        this.cl = cl;
        this.player = player;
    }

    void setAioParam(Object p) { this.aioParam = p; }

    // ---------------------------------------------------------------------
    // 长按发送入口：弹窗（试听 / 发送 / 取消）
    // ---------------------------------------------------------------------

    /** @return true 表示这次长按被我们消费。 */
    boolean onSendLongClick(final EditText input) {
        try {
            if (input == null) return false;
            if (!"true".equalsIgnoreCase(cfg("send_enabled", "true"))) return false;
            CharSequence cs = input.getText();
            String raw = cs == null ? "" : cs.toString();
            if (raw.length() == 0) return false;
            String[] lines = raw.split("\n", -1);
            if (lines.length == 0) return false;
            if (!"#tts".equals(lines[0].trim())) return false;

            StringBuilder sb = new StringBuilder();
            for (int i = 1; i < lines.length; i++) {
                if (i > 1) sb.append('\n');
                sb.append(lines[i]);
            }
            final String text = sb.toString().trim();
            if (text.isEmpty()) {
                toast("TTS：没有可朗读的文本");
                return true;
            }
            showSendDialog(input, text);
        } catch (Throwable t) {
            failSend("发送语音异常: " + t);
        }
        return true;
    }

    /** 弹窗：可改文本、可试听（不关窗）、发送后关窗。 */
    private void showSendDialog(final EditText input, final String text0) {
        final Context actCtx = input.getContext();
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    Context dlgCtx = new ContextThemeWrapper(
                            actCtx, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
                    final EditText et = new EditText(dlgCtx);
                    et.setInputType(InputType.TYPE_CLASS_TEXT
                            | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                    et.setMinLines(2);
                    et.setMaxLines(6);
                    et.setText(text0);
                    et.setSelection(et.getText().length());
                    float d = actCtx.getResources().getDisplayMetrics().density;
                    FrameLayout wrap = new FrameLayout(dlgCtx);
                    int pad = (int) (20 * d);
                    wrap.setPadding(pad, (int) (8 * d), pad, 0);
                    wrap.addView(et, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT));

                    final AlertDialog dlg = new AlertDialog.Builder(dlgCtx)
                            .setTitle("TTS 发送语音")
                            .setView(wrap)
                            .setPositiveButton("发送", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface dialog, int which) {
                                    String t = et.getText() == null
                                            ? "" : et.getText().toString().trim();
                                    if (t.isEmpty()) {
                                        toast("TTS：没有可朗读的文本");
                                        return;
                                    }
                                    startSend(t, input);
                                }
                            })
                            .setNeutralButton("试听", null)
                            .setNegativeButton("取消", null)
                            .show();

                    Button preview = dlg.getButton(AlertDialog.BUTTON_NEUTRAL);
                    if (preview != null) {
                        preview.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                String t = et.getText() == null
                                        ? "" : et.getText().toString().trim();
                                if (t.isEmpty()) {
                                    toast("TTS：没有可朗读的文本");
                                    return;
                                }
                                previewTts(t);
                            }
                        });
                    }
                } catch (Throwable t) {
                    failSend("打开 TTS 发送窗口失败: " + t);
                }
            }
        });
    }

    /** 试听：按当前引擎读一遍（不关窗）。 */
    private void previewTts(String text) {
        String engine = cfg("tts_engine", "系统 TTS");
        ctx.log("send-tts: preview engine=" + engine + " len=" + text.length());
        if ("AI TTS".equals(engine)) {
            player.speakAi(text);
        } else {
            player.speakSystem(text);
        }
    }

    private void startSend(final String text, final EditText input) {
        if (sending) {
            toast("TTS：正在合成语音…");
            return;
        }
        sending = true;
        toast("TTS：正在合成语音…");
        ctx.log("send-tts: start textLen=" + text.length());

        String engine = cfg("tts_engine", "系统 TTS");
        if ("AI TTS".equals(engine)) {
            // 不论面板选了什么格式（mp3/wav/opus/aac/flac/pcm），
            // 统一在发送前解码为 PCM16LE 单声道，再走 silk 发送。
            player.requestAiBytes(text, new TtsPlayer.AiBytesCallback() {
                @Override public void onBytes(byte[] data, final String format) {
                    ctx.log("send-tts: ai bytes=" + data.length + " fmt=" + format);
                    if ("pcm".equalsIgnoreCase(format)) {
                        sendPcm(data, AudioDecoder.RAW_PCM_RATE, input);
                    } else {
                        decodeAndSend(data, format, input);
                    }
                }
                @Override public void onError(String message) {
                    failSend("AI TTS 失败: " + message);
                }
            });
        } else {
            player.synthesizeToPcm(text, new TtsPlayer.PcmCallback() {
                @Override public void onPcm(byte[] pcm, int sampleRate) {
                    ctx.log("send-tts: sys pcm bytes=" + pcm.length
                            + " sr=" + sampleRate);
                    sendPcm(pcm, sampleRate, input);
                }
                @Override public void onError(String message) {
                    failSend("TTS 合成失败: " + message);
                }
            });
        }
    }

    /** 非 pcm 格式：后台解码成 PCM16LE 单声道，再交给 sendPcm。 */
    private void decodeAndSend(final byte[] data, final String format, final EditText input) {
        Thread th = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Context app = ctx.hostApp();
                    File dir = null;
                    if (app != null) dir = app.getCacheDir();
                    if (dir == null) dir = ctx.filesDir();
                    File work = dir == null ? null : new File(dir, "qxw_tts_send");
                    AudioDecoder.Result r = AudioDecoder.decode(ctx, work, data, format);
                    ctx.log("send-tts: decoded fmt=" + format + " pcm=" + r.pcm.length
                            + " sr=" + r.sampleRate);
                    sendPcm(r.pcm, r.sampleRate, input);
                } catch (Throwable t) {
                    failSend("AI TTS 解码失败(" + format + "): " + t);
                }
            }
        }, "qxw-tts-dec");
        th.setDaemon(true);
        th.start();
    }

    private void sendPcm(final byte[] pcm, final int sampleRate, final EditText input) {
        Thread th = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Context app = ctx.hostApp();
                    if (app == null) {
                        failSend("无应用上下文");
                        return;
                    }
                    byte[] silk = SilkCodec.encode(ctx, cl, app, pcm, sampleRate);
                    File f = writeSilkFile(silk);
                    // 向上取整到秒（QQ 内部 round(ms/1000) 取秒），防末字被切
                    int dur = (int) Math.max(1L,
                            ((long) (pcm.length / 2) + sampleRate - 1) / Math.max(1, sampleRate));
                    boolean ok = sendVoice(f, dur, pcm, sampleRate);
                    if (!ok) {
                        failSend("发送语音失败");
                        return;
                    }
                    sending = false;
                    main.post(new Runnable() {
                        @Override public void run() {
                            try { input.setText(""); } catch (Throwable ignored) {}
                            toast("已发送语音");
                        }
                    });
                } catch (Throwable t) {
                    failSend("发送语音失败: " + t);
                }
            }
        }, "qxw-tts-send");
        th.setDaemon(true);
        th.start();
    }

    private File writeSilkFile(byte[] silk) throws Exception {
        Context app = ctx.hostApp();
        File base = null;
        if (app != null) base = app.getCacheDir();
        if (base == null) base = ctx.filesDir();
        File dir = new File(base, "qxw_tts_send");
        if (!dir.exists()) dir.mkdirs();
        else {
            long cutoff = System.currentTimeMillis() - 60L * 60L * 1000L;
            File[] old = dir.listFiles();
            if (old != null) {
                for (File of : old) {
                    if (of != null && of.isFile() && of.lastModified() < cutoff) {
                        //noinspection ResultOfMethodCallIgnored
                        of.delete();
                    }
                }
            }
        }
        File f = new File(dir, "tts_" + System.currentTimeMillis() + ".silk");
        FileOutputStream fos = new FileOutputStream(f);
        try {
            fos.write(silk);
        } finally {
            try { fos.close(); } catch (Throwable ignored) {}
        }
        return f;
    }

    // ---------------------------------------------------------------------
    // 发送语音消息
    // ---------------------------------------------------------------------

    private boolean sendVoice(File f, int durationSec, byte[] pcm, int sampleRate) throws Exception {
        Object param = aioParam;
        if (param == null) {
            ctx.log("send-tts: 没有 AIOParam（会话上下文缺失）");
            return false;
        }
        Object session = fieldByType(param, "com.tencent.aio.data.AIOSession");
        if (session == null) session = invokeNoArg(param, "p");
        if (session == null) {
            ctx.log("send-tts: 没有 AIOSession");
            return false;
        }
        Object contactAio = fieldByType(session, "com.tencent.aio.data.AIOContact");
        if (contactAio == null) contactAio = invokeNoArg(session, "b");
        if (contactAio == null) {
            ctx.log("send-tts: 没有 AIOContact");
            return false;
        }
        int chatType = intField(contactAio, "d");
        String peerUid = strField(contactAio, "e");
        String guildId = strField(contactAio, "f");
        if (peerUid == null) peerUid = "";
        if (guildId == null) guildId = "";

        Class<?> contactCls = Class.forName(
                "com.tencent.qqnt.kernelpublic.nativeinterface.Contact", false, cl);
        Constructor<?> ctor = contactCls.getConstructor(int.class, String.class, String.class);
        Object contact = ctor.newInstance(chatType, peerUid, guildId);

        // 优先走 QQ 自己的 createPttElement（会把 silk 拷到 QQ 富媒体目录并设正确的 filePath）
        Object me = null;
        try {
            me = createPttMsgElement(f, durationSec * 1000);
        } catch (Throwable t) {
            ctx.log("send-tts: qq createPttElement err " + t);
        }
        if (me == null) {
            ctx.log("send-tts: fallback manual PttElement");
            me = buildManualMsgElement(f, durationSec);
        }
        // QQ 新版语音气泡用 waveAmplitudes 画波形；空列表 → 本端气泡空白。
        applyWaveAmplitudes(me, pcm, sampleRate);
        ArrayList<Object> els = new ArrayList<Object>();
        els.add(me);

        Object ag = getKernelMsgApi();
        if (ag != null) {
            Object idObj = null;
            try {
                Method gm = findMethod(ag.getClass(), "generateMsgUniqueId", 1);
                if (gm != null) idObj = gm.invoke(ag, chatType);
            } catch (Throwable t) {
                ctx.log("send-tts: generateMsgUniqueId err " + t);
            }
            long id = idObj instanceof Number ? ((Number) idObj).longValue() : 0L;

            Method sm = findMethod(ag.getClass(), "sendMsg", 5);
            if (sm != null) {
                sm.invoke(ag, id, contact, els, new HashMap<Object, Object>(), makeCallback());
                ctx.log("send-tts: sendMsg id=" + id + " chatType=" + chatType);
                return true;
            }
            Method add = findMethod(ag.getClass(), "addSendMsg", 4);
            if (add != null) {
                add.invoke(ag, id, contact, els, new HashMap<Object, Object>());
                ctx.log("send-tts: addSendMsg id=" + id + " chatType=" + chatType);
                return true;
            }
        } else {
            ctx.log("send-tts: kernel msg api 不可用");
        }

        // 兜底：com.tencent.qqnt.msg.MsgService.i(Contact, ArrayList)
        try {
            Class<?> msCls = Class.forName("com.tencent.qqnt.msg.MsgService", false, cl);
            Object inst = null;
            for (Field fd : msCls.getDeclaredFields()) {
                if (fd.getType() == msCls) {
                    fd.setAccessible(true);
                    inst = fd.get(null);
                    break;
                }
            }
            if (inst == null) inst = msCls.newInstance();
            Method mi = findMethod(msCls, "i", 2);
            if (mi != null) {
                mi.invoke(inst, contact, els);
                ctx.log("send-tts: MsgService.i invoked chatType=" + chatType);
                return true;
            }
        } catch (Throwable t) {
            ctx.log("send-tts: MsgService.i fallback err " + t);
        }
        return false;
    }

    /**
     * 调 QQ 自己的 IMsgUtilApi.createPttElement(origPath, durationMs[, audioData])。
     * 它内部：getRichMediaFilePathForMobileQQSend 取 QQ 富媒体路径 + 复制文件 +
     * duration=round(ms/1000) + formatType/voiceType/voiceChangeType 全设好。
     */
    private Object createPttMsgElement(File f, int durMs) {
        try {
            Class<?> qroute = Class.forName("com.tencent.mobileqq.qroute.QRoute", false, cl);
            Method api = qroute.getMethod("api", Class.class);
            Class<?> utilCls = Class.forName("com.tencent.qqnt.msg.api.IMsgUtilApi", false, cl);
            Object util = api.invoke(null, utilCls);
            if (util == null) return null;
            String path = f.getAbsolutePath();
            for (Method m : util.getClass().getMethods()) {
                if (!"createPttElement".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                try {
                    if (pt.length == 2 && pt[0] == String.class && pt[1] == int.class) {
                        Object r = m.invoke(util, path, durMs);
                        if (r != null) {
                            ctx.log("send-tts: qq createPttElement(2) ok");
                            return r;
                        }
                    } else if (pt.length == 3 && pt[0] == String.class && pt[1] == int.class
                            && List.class.isAssignableFrom(pt[2])) {
                        Object r = m.invoke(util, path, durMs, new ArrayList<Object>());
                        if (r != null) {
                            ctx.log("send-tts: qq createPttElement(3) ok");
                            return r;
                        }
                    }
                } catch (Throwable t) {
                    ctx.log("send-tts: createPttElement invoke err " + t);
                }
            }
        } catch (Throwable t) {
            ctx.log("send-tts: qroute api err " + t);
        }
        return null;
    }

    /**
     * 给 PttElement 塞 waveAmplitudes：QQ 新版语音气泡用这串 byte 画波形，
     * 空列表时本端气泡画不出东西（空白、点不了播放）。
     */
    private void applyWaveAmplitudes(Object msgEl, byte[] pcm, int sampleRate) {
        try {
            Object ptt = null;
            try {
                Method gm = msgEl.getClass().getMethod("getPttElement");
                ptt = gm.invoke(msgEl);
            } catch (Throwable ignored) {
            }
            if (ptt == null) ptt = readField(msgEl, "pttElement");
            if (ptt == null) {
                ctx.log("send-tts: no pttElement for wave");
                return;
            }
            int frames = pcm.length / 2;
            if (frames <= 0) return;
            int n = 32;
            ArrayList<Byte> amps = new ArrayList<Byte>(n);
            for (int i = 0; i < n; i++) {
                int s = (int) ((long) i * frames / n);
                int e = (int) ((long) (i + 1) * frames / n);
                if (e <= s) e = s + 1;
                if (e > frames) e = frames;
                long sum = 0;
                int cnt = 0;
                for (int k = s; k < e; k++) {
                    int lo = pcm[k * 2] & 0xff;
                    int hi = pcm[k * 2 + 1];
                    int v = (short) ((hi << 8) | lo);
                    sum += Math.abs(v);
                    cnt++;
                }
                int avg = cnt == 0 ? 0 : (int) (sum / cnt);
                int scaled = Math.min(255, (int) (avg * 255L / 32768L) * 2 + 8);
                amps.add((byte) (scaled & 0xff));
            }
            boolean ok = false;
            try {
                Field f = ptt.getClass().getField("waveAmplitudes");
                f.setAccessible(true);
                f.set(ptt, amps);
                ok = true;
            } catch (Throwable ignored) {
            }
            if (!ok) {
                for (Method m : ptt.getClass().getMethods()) {
                    if (m.getName().equals("setWaveAmplitudes") && m.getParameterCount() == 1) {
                        m.invoke(ptt, amps);
                        ok = true;
                        break;
                    }
                }
            }
            ctx.log("send-tts: waveAmplitudes set=" + ok + " n=" + amps.size()
                    + " dur=" + readField(ptt, "duration")
                    + " path=" + readField(ptt, "filePath"));
        } catch (Throwable t) {
            ctx.log("send-tts: applyWaveAmplitudes err " + t);
        }
    }

    /** 手搓 MsgElement（QQ createPttElement 不可用时的兜底）。 */
    private Object buildManualMsgElement(File f, int durationSec) throws Exception {
        Class<?> pttCls = Class.forName(
                "com.tencent.qqnt.kernel.nativeinterface.PttElement", false, cl);
        Object ptt = pttCls.newInstance();
        set(ptt, "setFileName", f.getName());
        set(ptt, "setFilePath", f.getAbsolutePath());
        set(ptt, "setMd5HexStr", md5Hex(f));
        set(ptt, "setFileSize", f.length());
        set(ptt, "setDuration", durationSec);
        set(ptt, "setFormatType", 1);
        set(ptt, "setVoiceType", 2);
        set(ptt, "setVoiceChangeType", 0);
        set(ptt, "setCanConvert2Text", Boolean.FALSE);
        set(ptt, "setFileId", 0);
        set(ptt, "setFileUuid", "");
        set(ptt, "setText", "");

        Class<?> meCls = Class.forName(
                "com.tencent.qqnt.kernel.nativeinterface.MsgElement", false, cl);
        Object me = meCls.newInstance();
        set(me, "setElementType", 4);
        set(me, "setPttElement", ptt);
        return me;
    }

    private Object getKernelMsgApi() {
        try {
            Class<?> fCls = Class.forName("com.tencent.qqnt.msg.f", false, cl);
            Method m = fCls.getDeclaredMethod("f");
            m.setAccessible(true);
            return m.invoke(null);
        } catch (Throwable t) {
            ctx.log("send-tts: kernel msg api err " + t);
            return null;
        }
    }

    private Object makeCallback() {
        try {
            Class<?> cbCls = Class.forName(
                    "com.tencent.qqnt.kernel.nativeinterface.IOperateCallback", false, cl);
            ClassLoader l = cbCls.getClassLoader() != null ? cbCls.getClassLoader() : cl;
            return Proxy.newProxyInstance(l, new Class<?>[]{cbCls}, new InvocationHandler() {
                @Override public Object invoke(Object proxy, Method method, Object[] args) {
                    if ("onResult".equals(method.getName())) {
                        int code = args != null && args.length > 0 && args[0] instanceof Number
                                ? ((Number) args[0]).intValue() : -1;
                        String msg = args != null && args.length > 1 ? String.valueOf(args[1]) : "";
                        ctx.log("send-tts: sendMsg result code=" + code + " msg=" + msg);
                    }
                    return null;
                }
            });
        } catch (Throwable t) {
            ctx.log("send-tts: makeCallback err " + t);
            return null;
        }
    }

    // ---------------------------------------------------------------------
    // 反射小工具
    // ---------------------------------------------------------------------

    private void set(Object target, String setter, Object value) throws Exception {
        Method m = findMethod(target.getClass(), setter, 1);
        if (m == null) return;
        m.invoke(target, value);
    }

    private static Method findMethod(Class<?> cls, String name, int argc) {
        Method fallback = null;
        for (Method m : cls.getMethods()) {
            if (!name.equals(m.getName()) || m.getParameterCount() != argc) continue;
            if (fallback == null) fallback = m;
        }
        return fallback;
    }

    private static Object fieldByType(Object target, String typeName) {
        Class<?> k = target.getClass();
        while (k != null && k != Object.class) {
            for (Field f : k.getDeclaredFields()) {
                if (f.getType().getName().equals(typeName)) {
                    try {
                        f.setAccessible(true);
                        return f.get(target);
                    } catch (Throwable ignored) {
                    }
                }
            }
            k = k.getSuperclass();
        }
        return null;
    }

    private static Object invokeNoArg(Object target, String name) {
        Class<?> k = target.getClass();
        while (k != null && k != Object.class) {
            for (Method m : k.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == 0) {
                    try {
                        m.setAccessible(true);
                        return m.invoke(target);
                    } catch (Throwable ignored) {
                    }
                }
            }
            k = k.getSuperclass();
        }
        return null;
    }

    private static int intField(Object target, String name) {
        Object v = readField(target, name);
        if (v instanceof Number) return ((Number) v).intValue();
        return 0;
    }

    private static String strField(Object target, String name) {
        Object v = readField(target, name);
        return v instanceof String ? (String) v : null;
    }

    private static Object readField(Object target, String name) {
        Class<?> k = target.getClass();
        while (k != null && k != Object.class) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (Throwable ignored) {
            }
            k = k.getSuperclass();
        }
        return null;
    }

    private static String md5Hex(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
        byte[] d = md.digest();
        StringBuilder sb = new StringBuilder(32);
        for (byte b : d) {
            String h = Integer.toHexString(b & 0xff);
            if (h.length() < 2) sb.append('0');
            sb.append(h);
        }
        return sb.toString().toUpperCase();
    }

    // ---------------------------------------------------------------------

    private void failSend(String msg) {
        sending = false;
        ctx.log(msg);
        toast(msg);
    }

    private void toast(final String msg) {
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    Context c = ctx.hostApp();
                    if (c != null) Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private String cfg(String key, String def) {
        try {
            String v = ctx.getConfig(key, def);
            return v == null ? def : v;
        } catch (Throwable t) {
            return def;
        }
    }
}