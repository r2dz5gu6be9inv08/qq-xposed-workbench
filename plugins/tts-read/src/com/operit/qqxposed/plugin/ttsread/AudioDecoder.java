package com.operit.qqxposed.plugin.ttsread;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import com.operit.qqxposed.api.PluginContext;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.Locale;

/**
 * 任意音频格式（mp3/wav/opus/aac/flac）→ PCM16LE 单声道。
 *
 * AI TTS（OpenAI 兼容 /v1/audio/speech）输出的格式由 response_format 决定，
 * 但 QQ 语音发送链路只吃 PCM16LE 单声道（要再编 silk）。所以无论接口给哪种格式，
 * 都在发送前统一解码成 PCM。
 *
 * 实现走系统 MediaExtractor（按字节内容嗅探容器）+ MediaCodec 硬解，
 * 不依赖任何第三方库。pcm 是裸流，MediaExtractor 识别不了，单独处理。
 */
final class AudioDecoder {

    /** 解码结果：pcm 为 16bit little-endian 单声道；sampleRate 为其采样率。 */
    static final class Result {
        byte[] pcm;
        int sampleRate;
    }

    private AudioDecoder() {}

    /** OpenAI 的 pcm 约定：24kHz、单声道、16bit little-endian。 */
    static final int RAW_PCM_RATE = 24000;

    /**
     * @param data 接口返回的原始音频字节
     * @param formatHint 面板里选的格式（mp3/wav/opus/aac/flac/pcm），仅作参考
     */
    static Result decode(PluginContext ctx, File workDir, byte[] data, String formatHint)
            throws Exception {
        if (data == null || data.length == 0) throw new IllegalStateException("音频数据为空");
        String fmt = formatHint == null ? "" : formatHint.trim().toLowerCase(Locale.ROOT);

        // 先按魔数嗅探真实容器（防「选了 pcm 但接口实际返回 mp3/wav」之类错配）
        String sniffed = sniff(data);
        if ("pcm".equals(fmt)) {
            if (sniffed == null) {
                // 真的是裸 PCM：24kHz 单声道 16bit LE，直接返回
                Result r = new Result();
                r.pcm = data;
                r.sampleRate = RAW_PCM_RATE;
                return r;
            }
            fmt = sniffed; // 实际是容器格式，走解码
        } else if (fmt.isEmpty()) {
            if (sniffed == null) {
                Result r = new Result();
                r.pcm = data;
                r.sampleRate = RAW_PCM_RATE;
                return r;
            }
            fmt = sniffed;
        }

        if (workDir == null) throw new IllegalStateException("无缓存目录");
        if (!workDir.exists()) workDir.mkdirs();
        File tmp = new File(workDir, "dec_" + System.currentTimeMillis() + "." + extFor(fmt));
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            fos.write(data);
        } finally {
            try { fos.close(); } catch (Throwable ignored) {}
        }
        try {
            return decodeFile(ctx, tmp);
        } finally {
            try { tmp.delete(); } catch (Throwable ignored) {}
        }
    }

    /** 用 MediaExtractor + MediaCodec 把音频文件解成 PCM16LE 单声道。 */
    private static Result decodeFile(PluginContext ctx, File f) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        try {
            ex.setDataSource(f.getAbsolutePath());
            int track = -1;
            MediaFormat inFmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat mf = ex.getTrackFormat(i);
                String mime = mf.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    inFmt = mf;
                    break;
                }
            }
            if (track < 0 || inFmt == null) throw new IllegalStateException("未找到音频轨道");
            ex.selectTrack(track);

            String mime = inFmt.getString(MediaFormat.KEY_MIME);
            int inRate = inFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 0;
            int inCh = inFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;

            // 请求 16bit PCM 输出（部分解码器默认浮点）
            try {
                inFmt.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
            } catch (Throwable ignored) {}

            dec = MediaCodec.createDecoderByType(mime);
            dec.configure(inFmt, null, null, 0);
            dec.start();

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            int outRate = inRate > 0 ? inRate : RAW_PCM_RATE;
            int outCh = inCh > 0 ? inCh : 1;
            int outEncoding = AudioFormat.ENCODING_PCM_16BIT;
            boolean inputDone = false;
            boolean outputDone = false;
            long idleDeadline = System.currentTimeMillis() + 15000L; // 空转保护

            while (!outputDone) {
                if (!inputDone) {
                    int inIdx = dec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = dec.getInputBuffer(inIdx);
                        if (inBuf == null) {
                            inputDone = true;
                        } else {
                            inBuf.clear();
                            int size = ex.readSampleData(inBuf, 0);
                            if (size < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                long pts = ex.getSampleTime();
                                dec.queueInputBuffer(inIdx, 0, size, pts, 0);
                                ex.advance();
                            }
                        }
                    }
                }

                int outIdx = dec.dequeueOutputBuffer(bi, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        outRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    }
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        outCh = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        outEncoding = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    }
                    idleDeadline = System.currentTimeMillis() + 15000L;
                } else if (outIdx >= 0) {
                    ByteBuffer ob = dec.getOutputBuffer(outIdx);
                    if (ob != null && bi.size > 0) {
                        ob.position(bi.offset);
                        ob.limit(bi.offset + bi.size);
                        byte[] chunk = new byte[bi.size];
                        ob.get(chunk);
                        out.write(chunk, 0, chunk.length);
                    }
                    dec.releaseOutputBuffer(outIdx, false);
                    idleDeadline = System.currentTimeMillis() + 15000L;
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (inputDone && System.currentTimeMillis() > idleDeadline) {
                        // 输入已结束仍无输出，放弃等待
                        break;
                    }
                }
            }

            byte[] raw = out.toByteArray();
            if (raw.length == 0) throw new IllegalStateException("解码得到空 PCM");
            if (outEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                raw = floatToPcm16(raw);
            } else if (outEncoding == AudioFormat.ENCODING_PCM_8BIT) {
                raw = pcm8ToPcm16(raw);
            }
            if (outCh > 1) raw = downmixToMono(raw, outCh);

            ctx.log("audiodec: " + mime + " inRate=" + inRate + " inCh=" + inCh
                    + " -> outRate=" + outRate + " outCh=" + outCh
                    + " enc=" + outEncoding + " pcm=" + raw.length);

            Result r = new Result();
            r.pcm = raw;
            r.sampleRate = outRate > 0 ? outRate : RAW_PCM_RATE;
            return r;
        } finally {
            if (dec != null) {
                try { dec.stop(); } catch (Throwable ignored) {}
                try { dec.release(); } catch (Throwable ignored) {}
            }
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    /** 4 字节小端 float → 16bit 有符号小端。 */
    private static byte[] floatToPcm16(byte[] in) {
        int samples = in.length / 4;
        byte[] out = new byte[samples * 2];
        for (int i = 0; i < samples; i++) {
            int b = i * 4;
            int bits = (in[b] & 0xff) | ((in[b + 1] & 0xff) << 8)
                    | ((in[b + 2] & 0xff) << 16) | ((in[b + 3] & 0xff) << 24);
            float v = Float.intBitsToFloat(bits);
            int s = (int) Math.round(v * 32767f);
            if (s > 32767) s = 32767;
            if (s < -32768) s = -32768;
            out[i * 2] = (byte) (s & 0xff);
            out[i * 2 + 1] = (byte) ((s >> 8) & 0xff);
        }
        return out;
    }

    /** 8bit 无符号 PCM → 16bit 有符号小端。 */
    private static byte[] pcm8ToPcm16(byte[] in) {
        byte[] out = new byte[in.length * 2];
        for (int i = 0; i < in.length; i++) {
            int s = ((in[i] & 0xff) - 128) << 8;
            out[i * 2] = (byte) (s & 0xff);
            out[i * 2 + 1] = (byte) ((s >> 8) & 0xff);
        }
        return out;
    }

    /** 多声道交错 16bit → 单声道（各声道取平均）。 */
    private static byte[] downmixToMono(byte[] in, int channels) {
        int frameBytes = channels * 2;
        int frames = in.length / frameBytes;
        if (frames <= 0) return new byte[0];
        byte[] out = new byte[frames * 2];
        for (int i = 0; i < frames; i++) {
            int base = i * frameBytes;
            int sum = 0;
            for (int c = 0; c < channels; c++) {
                int lo = in[base + c * 2] & 0xff;
                int hi = in[base + c * 2 + 1];
                sum += (short) ((hi << 8) | lo);
            }
            int avg = sum / channels;
            if (avg > 32767) avg = 32767;
            if (avg < -32768) avg = -32768;
            out[i * 2] = (byte) (avg & 0xff);
            out[i * 2 + 1] = (byte) ((avg >> 8) & 0xff);
        }
        return out;
    }

    /** 按魔数嗅探容器格式，识别不了返回 null。 */
    private static String sniff(byte[] d) {
        if (d == null || d.length < 4) return null;
        if (d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F') return "wav";
        if (d[0] == 'O' && d[1] == 'g' && d[2] == 'g' && d[3] == 'S') return "ogg";
        if (d[0] == 'f' && d[1] == 'L' && d[2] == 'a' && d[3] == 'C') return "flac";
        if (d[0] == 'I' && d[1] == 'D' && d[2] == '3') return "mp3";
        int b0 = d[0] & 0xff, b1 = d[1] & 0xff;
        if (b0 == 0xFF && (b1 & 0xE0) == 0xE0) {
            // ADTS AAC: 0xFFF1/0xFFF9; MP3 帧同步: 0xFFFB/0xFFF3/0xFFFA/0xFFF2
            int b1n = b1 & 0x06;
            if (b1n == 0x00 || b1n == 0x02) return "aac";
            return "mp3";
        }
        return null;
    }

    private static String extFor(String fmt) {
        if (fmt == null || fmt.isEmpty()) return "bin";
        String f = fmt.toLowerCase(Locale.ROOT);
        if ("opus".equals(f)) return "ogg";
        if ("pcm".equals(f)) return "pcm";
        return f;
    }
}
