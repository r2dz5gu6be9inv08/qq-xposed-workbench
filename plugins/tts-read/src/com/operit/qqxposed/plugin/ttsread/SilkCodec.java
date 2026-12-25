package com.operit.qqxposed.plugin.ttsread;

import android.content.Context;

import com.operit.qqxposed.api.PluginContext;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * 用 QQ 自带的 silk 编解码（libcodecsilk → com.tencent.mobileqq.utils.SilkCodecWrapper）
 * 把 PCM16LE 单声道编成 QQ 语音文件。
 *
 * 输出格式（实测 QQ 9.3.95 的 PTT silk 文件一致）：
 *   10 字节头（0x02 + "#!SILK_V3"） + 若干帧 [uint16 LE 帧长][帧负载]
 */
final class SilkCodec {

    private SilkCodec() {}

    /** 腾讯 silk 文件头：0x02 + "#!SILK_V3"。 */
    static byte[] defaultHeader() {
        byte[] h = new byte[10];
        h[0] = 0x02;
        byte[] s = hexAscii("#!SILK_V3");
        System.arraycopy(s, 0, h, 1, 9);
        return h;
    }

    private static byte[] hexAscii(String s) {
        try {
            return s.getBytes("US-ASCII");
        } catch (Throwable t) {
            return new byte[0];
        }
    }

    /** 优先用 QQ 的 RecordParams.getSilkHeadBytes(sampleRate) 生成头，失败用固定头。 */
    private static byte[] header(ClassLoader cl, int sampleRate) {
        try {
            Class<?> rp = Class.forName("com.tencent.mobileqq.utils.RecordParams", false, cl);
            Method m = rp.getDeclaredMethod("getSilkHeadBytes", int.class);
            m.setAccessible(true);
            Object r = m.invoke(null, sampleRate);
            if (r instanceof byte[] && ((byte[]) r).length == 10) return (byte[]) r;
        } catch (Throwable ignored) {
        }
        return defaultHeader();
    }

    /**
     * silk 编码支持的采样率只有 8000/12000/16000/24000（同 QAuxv「仅支持 8000Hz 12000Hz
     * 16000Hz 24000Hz」）。32k/44.1k/48k 编出来的流能发出但播不了（点播放立刻停）。
     */
    static boolean isSupportedSampleRate(int sr) {
        return sr == 8000 || sr == 12000 || sr == 16000 || sr == 24000;
    }

    /** 编码前把不受支持的采样率拉到 24000（不够高就保留，够高就下采样）。 */
    static int normalizeSampleRate(int sr) {
        if (isSupportedSampleRate(sr)) return sr;
        return 24000;
    }

    /** 线性重采样（16bit LE mono）。系统 TTS 给了非 silk 支持率的采样率时用。 */
    static byte[] resamplePcm16(byte[] pcm, int from, int to) {
        if (from == to || from <= 0 || to <= 0) return pcm;
        int inSamples = pcm.length / 2;
        if (inSamples <= 0) return pcm;
        int outSamples = (int) ((long) inSamples * to / from);
        if (outSamples <= 0) return new byte[0];
        byte[] out = new byte[outSamples * 2];
        for (int i = 0; i < outSamples; i++) {
            double pos = (double) i * from / to;
            int i0 = (int) pos;
            double frac = pos - i0;
            int i1 = i0 + 1 < inSamples ? i0 + 1 : inSamples - 1;
            int s0 = (short) ((pcm[2 * i0] & 0xff) | ((pcm[2 * i0 + 1] & 0xff) << 8));
            int s1 = (short) ((pcm[2 * i1] & 0xff) | ((pcm[2 * i1 + 1] & 0xff) << 8));
            int v = (int) (s0 + (s1 - s0) * frac);
            if (v > 32767) v = 32767;
            if (v < -32768) v = -32768;
            out[2 * i] = (byte) (v & 0xff);
            out[2 * i + 1] = (byte) ((v >> 8) & 0xff);
        }
        return out;
    }

    /**
     * PCM16LE mono → QQ silk 文件字节。
     * @param sampleRate PCM 采样率（不支持时内部重采样到 24000）
     */
    static byte[] encode(PluginContext ctx, ClassLoader cl, Context app,
                         byte[] pcm, int sampleRate) throws Exception {
        if (pcm == null || pcm.length < 2) throw new IllegalStateException("PCM 为空");
        if (!isSupportedSampleRate(sampleRate)) {
            int to = normalizeSampleRate(sampleRate);
            ctx.log("silk: 采样率 " + sampleRate + " 不受支持，重采样到 " + to);
            pcm = resamplePcm16(pcm, sampleRate, to);
            sampleRate = to;
        }
        if (pcm.length % 2 != 0) {
            byte[] tmp = new byte[pcm.length - 1];
            System.arraycopy(pcm, 0, tmp, 0, tmp.length);
            pcm = tmp;
        }

        Class<?> wrap = Class.forName("com.tencent.mobileqq.utils.SilkCodecWrapper", false, cl);
        Object w = null;
        try {
            Constructor<?> ctor = wrap.getDeclaredConstructor(Context.class);
            ctor.setAccessible(true);
            w = ctor.newInstance(app);

            // 编码模式：实例里唯一的 boolean 字段（f）置 true
            boolean flagSet = false;
            for (Field f : wrap.getDeclaredFields()) {
                if (f.getType() == boolean.class && !Modifier.isStatic(f.getModifiers())) {
                    f.setAccessible(true);
                    f.setBoolean(w, true);
                    flagSet = true;
                    break;
                }
            }
            if (!flagSet) throw new IllegalStateException("SilkCodecWrapper 无 boolean 模式字段");

            Method init = wrap.getMethod("init", int.class, int.class, int.class);
            init.invoke(w, sampleRate, 24000, 1);

            Method enc = null;
            for (Method m : wrap.getMethods()) {
                if (!"encode".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 3 && pt[0] == byte[].class
                        && pt[1] == byte[].class && pt[2] == int.class) {
                    enc = m;
                    break;
                }
            }
            if (enc == null) throw new IllegalStateException("SilkCodecWrapper.encode 不存在");

            int frameBytes = sampleRate / 25; // 20ms，16bit 单声道
            if (frameBytes <= 0) throw new IllegalStateException("frameBytes=" + frameBytes);
            byte[] frame = new byte[frameBytes];
            byte[] outBuf = new byte[Math.max(frameBytes * 2, 4096)];

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(header(cl, sampleRate));
            int off = 0;
            int frames = 0;
            while (off + frameBytes <= pcm.length) {
                System.arraycopy(pcm, off, frame, 0, frameBytes);
                off += frameBytes;
                Object r = enc.invoke(w, frame, outBuf, frameBytes);
                int n = r instanceof Number ? ((Number) r).intValue() : 0;
                if (n <= 0) throw new IllegalStateException("silk encode 返回 " + n);
                if (n > 0xFFFF) n = 0xFFFF;
                out.write(n & 0xff);
                out.write((n >> 8) & 0xff);
                out.write(outBuf, 0, n);
                frames++;
            }
            // 尾部不足一帧的 PCM：补零凑整帧再编码，免得末尾丢声
            if (off < pcm.length) {
                int rem = pcm.length - off;
                java.util.Arrays.fill(frame, (byte) 0);
                System.arraycopy(pcm, off, frame, 0, rem);
                Object r = enc.invoke(w, frame, outBuf, frameBytes);
                int n = r instanceof Number ? ((Number) r).intValue() : 0;
                if (n > 0) {
                    if (n > 0xFFFF) n = 0xFFFF;
                    out.write(n & 0xff);
                    out.write((n >> 8) & 0xff);
                    out.write(outBuf, 0, n);
                    frames++;
                }
            }
            if (frames == 0) throw new IllegalStateException("PCM 不足一帧（" + pcm.length + "B）");
            ctx.log("silk encode ok: sr=" + sampleRate + " pcm=" + pcm.length
                    + " frames=" + frames + " out=" + out.size());
            return out.toByteArray();
        } finally {
            if (w != null) {
                try {
                    Method rel = wrap.getMethod("release");
                    rel.invoke(w);
                } catch (Throwable ignored) {
                }
            }
        }
    }
}