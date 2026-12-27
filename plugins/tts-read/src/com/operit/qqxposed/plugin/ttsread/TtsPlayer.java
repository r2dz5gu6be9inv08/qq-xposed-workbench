package com.operit.qqxposed.plugin.ttsread;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.widget.Toast;

import com.operit.qqxposed.api.PluginContext;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Iterator;
import java.util.Locale;

/** TTS 播放 + 合成：系统 TextToSpeech（直接播 / 合成 PCM）与 AI TTS（OpenAI 兼容 /v1/audio/speech）。 */
final class TtsPlayer {

    /** 系统 TTS 合成 PCM 回调。pcm 为 16bit little-endian 单声道。 */
    interface PcmCallback {
        void onPcm(byte[] pcm, int sampleRate);
        void onError(String message);
    }

    /** AI TTS 请求回调：返回音频字节（格式见 ai_format）。 */
    interface AiBytesCallback {
        void onBytes(byte[] data, String format);
        void onError(String message);
    }

    private final PluginContext ctx;
    private final Handler main = new Handler(Looper.getMainLooper());

    // 系统 TTS
    private TextToSpeech tts;
    private boolean ttsReady;
    private String pendingText;
    private float pendingRate = 1f;
    private float pendingPitch = 1f;
    private String pendingPcmText;
    private PcmCallback pendingPcmCb;

    // 播放器
    private MediaPlayer player;
    private AudioTrack track;

    private volatile boolean aiBusy;
    private volatile boolean synthBusy;

    TtsPlayer(PluginContext ctx) {
        this.ctx = ctx;
    }

    // ---------------------------------------------------------------------
    // 系统 TTS（懒初始化，共用实例）
    // ---------------------------------------------------------------------

    private boolean ensureTts() {
        if (tts != null) return true;
        Context app = ctx.hostApp();
        if (app == null) {
            toast("系统 TTS 不可用：无应用上下文");
            return false;
        }
        try {
            tts = new TextToSpeech(app, new TextToSpeech.OnInitListener() {
                @Override public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true;
                        try { tts.setLanguage(Locale.getDefault()); } catch (Throwable ignored) {}
                        String t = pendingText;
                        float r = pendingRate, p = pendingPitch;
                        pendingText = null;
                        if (t != null) doSpeak(t, r, p);
                        String st = pendingPcmText;
                        PcmCallback scb = pendingPcmCb;
                        pendingPcmText = null;
                        pendingPcmCb = null;
                        if (st != null && scb != null) doSynthesize(st, scb);
                    } else {
                        ttsReady = false;
                        pendingText = null;
                        PcmCallback scb = pendingPcmCb;
                        pendingPcmText = null;
                        pendingPcmCb = null;
                        toast("系统 TTS 初始化失败，请检查系统语音引擎");
                        if (scb != null) {
                            synthBusy = false;
                            scb.onError("系统 TTS 初始化失败，请检查系统语音引擎");
                        }
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            tts = null;
            toast("系统 TTS 启动失败: " + t);
            return false;
        }
    }

    void speakSystem(final String text) {
        final float rate = clampRate(pct(cfg("sys_rate", "100")));
        final float pitch = clampRate(pct(cfg("sys_pitch", "100")));

        if (tts == null) {
            if (!ensureTts()) return;
            pendingText = text;
            pendingRate = rate;
            pendingPitch = pitch;
            return;
        }

        if (ttsReady) {
            doSpeak(text, rate, pitch);
        } else {
            pendingText = text;
            pendingRate = rate;
            pendingPitch = pitch;
        }
    }

    private void doSpeak(String text, float rate, float pitch) {
        try {
            tts.setSpeechRate(rate);
            tts.setPitch(pitch);
            int r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "qxw-tts");
            if (r == TextToSpeech.ERROR) toast("系统 TTS 请求失败");
        } catch (Throwable t) {
            toast("系统 TTS 播放失败: " + t);
        }
    }

    /**
     * 把文本合成成 PCM16LE（走系统 TTS）。
     * 优先 UtteranceProgressListener.onAudioAvailable 直接收 PCM；
     * 收不到时回退解析 synthesizeToFile 落盘的 WAV。
     */
    void synthesizeToPcm(final String text, final PcmCallback cb) {
        if (synthBusy) {
            cb.onError("上一次合成尚未结束");
            return;
        }
        synthBusy = true;
        if (tts == null) {
            if (!ensureTts()) {
                synthBusy = false;
                cb.onError("系统 TTS 不可用");
                return;
            }
        }
        if (!ttsReady) {
            pendingPcmText = text;
            pendingPcmCb = cb;
            return;
        }
        doSynthesize(text, cb);
    }

    private void doSynthesize(final String text, final PcmCallback cb) {
        final File dir = cacheDir();
        if (dir == null) {
            synthBusy = false;
            cb.onError("无缓存目录");
            return;
        }
        if (!dir.exists()) dir.mkdirs();
        final File wav = new File(dir, "send_" + System.currentTimeMillis() + ".wav");
        final String uid = "qxw-send-" + System.currentTimeMillis();
        final ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        final int[] sr = {0};

        try {
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {}

                @Override public void onDone(final String id) {
                    if (!uid.equals(id)) return;
                    final byte[] data = pcm.toByteArray();
                    final int rate = sr[0];
                    main.post(new Runnable() {
                        @Override public void run() {
                            finishSynthesis(data, rate, wav, cb);
                        }
                    });
                }

                @Override public void onError(String id) {
                    if (!uid.equals(id)) return;
                    synthBusy = false;
                    cb.onError("系统 TTS 合成失败");
                }

                @Override
                public void onBeginSynthesis(String id, int sampleRateInHz, int audioFormat, int channelCount) {
                    if (uid.equals(id)) sr[0] = sampleRateInHz;
                }

                @Override public void onAudioAvailable(String id, byte[] audio) {
                    if (uid.equals(id) && audio != null) {
                        try { pcm.write(audio); } catch (Throwable ignored) {}
                    }
                }
            });
            int r = tts.synthesizeToFile(text, null, wav, uid);
            if (r == TextToSpeech.ERROR) {
                synthBusy = false;
                cb.onError("系统 TTS 合成请求失败");
            }
        } catch (Throwable t) {
            synthBusy = false;
            cb.onError("系统 TTS 合成异常: " + t);
        }
    }

    private void finishSynthesis(byte[] pcm, int rate, File wav, PcmCallback cb) {
        try {
            try { tts.setOnUtteranceProgressListener(null); } catch (Throwable ignored) {}
            byte[] data = pcm;
            int sampleRate = rate;
            if (data == null || data.length == 0) {
                // 回退：部分引擎不走 onAudioAvailable，读 WAV 文件自己拆 PCM
                Object[] parsed = parseWav(wav);
                if (parsed != null) {
                    data = (byte[]) parsed[0];
                    sampleRate = (Integer) parsed[1];
                }
            }
            try { if (wav.exists()) wav.delete(); } catch (Throwable ignored) {}
            synthBusy = false;
            if (data == null || data.length < 2) {
                cb.onError("系统 TTS 未返回音频数据");
                return;
            }
            if (sampleRate <= 0) sampleRate = 16000;
            cb.onPcm(data, sampleRate);
        } catch (Throwable t) {
            synthBusy = false;
            cb.onError("读取合成结果失败: " + t);
        }
    }

    /** 解析 WAV（RIFF）→ {pcmBytes, sampleRate}；不是 WAV 返回 null。 */
    private static Object[] parseWav(File f) {
        try {
            if (f == null || !f.exists() || f.length() < 44) return null;
            byte[] d = readFile(f);
            if (!(d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F')) return null;
            int pos = 12;
            int sampleRate = 0;
            int dataOff = -1, dataLen = 0;
            while (pos + 8 <= d.length) {
                String id = new String(d, pos, 4, "US-ASCII");
                int size = (d[pos + 4] & 0xff) | ((d[pos + 5] & 0xff) << 8)
                        | ((d[pos + 6] & 0xff) << 16) | ((d[pos + 7] & 0xff) << 24);
                int body = pos + 8;
                if ("fmt ".equals(id) && body + 16 <= d.length) {
                    sampleRate = (d[body + 4] & 0xff) | ((d[body + 5] & 0xff) << 8)
                            | ((d[body + 6] & 0xff) << 16) | ((d[body + 7] & 0xff) << 24);
                } else if ("data".equals(id)) {
                    dataOff = body;
                    dataLen = Math.min(size, d.length - body);
                    break;
                }
                pos = body + size + (size & 1);
            }
            if (dataOff < 0 || dataLen <= 0) return null;
            byte[] pcm = new byte[dataLen];
            System.arraycopy(d, dataOff, pcm, 0, dataLen);
            return new Object[]{pcm, sampleRate};
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------------
    // AI TTS（OpenAI 兼容 /v1/audio/speech）
    // ---------------------------------------------------------------------

    void speakAi(final String text) {
        if (aiBusy) {
            toast("AI TTS 合成中…");
            return;
        }
        requestAiBytes(text, new AiBytesCallback() {
            @Override public void onBytes(byte[] data, final String format) {
                File dir = cacheDir();
                if (dir == null) {
                    fail("无法取得缓存目录");
                    return;
                }
                if (!dir.exists()) dir.mkdirs();
                try {
                    final File out = new File(dir, "tts_" + System.currentTimeMillis() + "." + extFor(format));
                    FileOutputStream fos = new FileOutputStream(out);
                    try {
                        fos.write(data);
                    } finally {
                        try { fos.close(); } catch (Throwable ignored) {}
                    }
                    main.post(new Runnable() {
                        @Override public void run() { playFile(out, format); }
                    });
                } catch (Throwable t) {
                    fail("保存音频失败: " + t);
                }
            }

            @Override public void onError(String message) {
                fail(message);
            }
        });
    }

    /** 发请求拿 AI TTS 音频字节（不开播）。 */
    void requestAiBytes(final String text, final AiBytesCallback cb) {
        if (aiBusy) {
            cb.onError("AI TTS 合成中…");
            return;
        }
        final String url = cfg("ai_url", "https://api.openai.com/v1/audio/speech").trim();
        final String key = cfg("ai_key", "").trim();
        final String model = cfg("ai_model", "tts-1").trim();
        final String voice = cfg("ai_voice", "alloy").trim();
        final String format = cfg("ai_format", "mp3").trim();
        final String instr = cfg("ai_instructions", "").trim();
        final String extra = cfg("ai_extra", "").trim();
        final float speed = clampRate(pct(cfg("ai_speed", "100")));

        if (url.isEmpty()) {
            cb.onError("未配置 AI TTS 接口地址");
            return;
        }
        if (voice.isEmpty()) {
            cb.onError("未配置 AI TTS 音色");
            return;
        }

        aiBusy = true;
        try {
            Thread th = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        byte[] data = doAiHttp(url, key, model, voice, format, instr, extra, speed, text);
                        cb.onBytes(data, format);
                    } catch (Throwable t) {
                        cb.onError(String.valueOf(t.getMessage() == null ? t : t.getMessage()));
                    } finally {
                        aiBusy = false;
                    }
                }
            }, "qxw-tts-ai");
            th.setDaemon(true);
            th.start();
        } catch (Throwable t) {
            aiBusy = false;
            cb.onError("AI TTS 启动失败: " + t);
        }
    }

    private byte[] doAiHttp(String url, String key, String model, String voice,
                            String format, String instr, String extra, float speed,
                            String text) throws Exception {
        // 协议：面板 ai_protocol 选择；地址里含 t2a_v2 也按 MiniMax 处理（兜底自动识别）
        String proto = cfg("ai_protocol", "OpenAI兼容").trim();
        boolean minimax = proto.toLowerCase(Locale.ROOT).contains("minimax")
                || url.toLowerCase(Locale.ROOT).contains("t2a_v2");
        ctx.log("ai tts proto=" + (minimax ? "MiniMax T2A v2" : "OpenAI") + " url=" + url);

        JSONObject body = minimax
                ? buildMinimaxBody(model, voice, format, extra, speed, text)
                : buildOpenAiBody(model, voice, format, instr, extra, speed, text);

        byte[] payload = body.toString().getBytes("UTF-8");
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(120000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", minimax ? "application/json" : "audio/*, application/json");
            if (!key.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setFixedLengthStreamingMode(payload.length);

            OutputStream os = conn.getOutputStream();
            try {
                os.write(payload);
                os.flush();
            } finally {
                try { os.close(); } catch (Throwable ignored) {}
            }

            int code = conn.getResponseCode();
            InputStream in = (code / 100 == 2) ? conn.getInputStream() : conn.getErrorStream();
            byte[] data = readAll(in);
            String contentType = conn.getContentType();

            if (code / 100 != 2) {
                throw new IllegalStateException("AI TTS HTTP " + code + ": " + snippet(data));
            }
            if (data.length == 0) {
                throw new IllegalStateException("AI TTS 返回空");
            }
            // JSON 响应：MiniMax 是把音频 hex 放在 data.audio 里；错误码在 base_resp
            boolean looksJson = data.length > 0 && data[0] == '{'
                    && (contentType == null || contentType.contains("json") || minimax);
            if (looksJson) {
                byte[] audio = parseJsonAudio(data);
                if (audio != null) return audio;
                throw new IllegalStateException("AI TTS 返回 JSON：" + snippet(data));
            }
            return data;
        } finally {
            conn.disconnect();
        }
    }

    /** OpenAI 兼容 /v1/audio/speech 请求体。 */
    private JSONObject buildOpenAiBody(String model, String voice, String format,
                                       String instr, String extra, float speed, String text)
            throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model.isEmpty() ? "tts-1" : model);
        body.put("input", text);
        body.put("voice", voice);
        if (!format.isEmpty()) body.put("response_format", format);
        if (Math.abs(speed - 1f) > 0.001f) body.put("speed", speed);
        if (!instr.isEmpty()) body.put("instructions", instr);
        mergeExtra(body, extra);
        return body;
    }

    /** MiniMax T2A v2（POST /v1/t2a_v2）请求体；非流式 + output_format=hex。 */
    private JSONObject buildMinimaxBody(String model, String voice, String format,
                                        String extra, float speed, String text)
            throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model.isEmpty() ? "speech-2.8-hd" : model);
        body.put("text", text);
        body.put("stream", false);
        body.put("output_format", "hex");

        JSONObject vs = new JSONObject();
        vs.put("voice_id", voice);
        // MiniMax speed 取值 [0.5,2]；我们的 slider 是百分比
        vs.put("speed", Math.max(0.5f, Math.min(2f, speed)));
        vs.put("vol", 1);
        vs.put("pitch", 0);
        body.put("voice_setting", vs);

        JSONObject as = new JSONObject();
        String f = (format == null || format.isEmpty()) ? "mp3" : format;
        as.put("format", f);
        // 24000：silk 编码支持的最高档，解码后无需再重采样
        as.put("sample_rate", 24000);
        if ("mp3".equalsIgnoreCase(f)) as.put("bitrate", 128000);
        as.put("channel", 1);
        body.put("audio_setting", as);

        mergeExtra(body, extra);
        return body;
    }

    private void mergeExtra(JSONObject body, String extra) {
        if (extra == null || extra.isEmpty()) return;
        try {
            JSONObject ex = new JSONObject(extra);
            Iterator<String> it = ex.keys();
            while (it.hasNext()) {
                String k = it.next();
                body.put(k, ex.opt(k));
            }
        } catch (Throwable t) {
            ctx.log("ai_extra JSON 无效，已忽略: " + t);
        }
    }

    /**
     * 从 JSON 响应里取音频字节：MiniMax 的 {"data":{"audio":"<hex>"},"base_resp":{...}}。
     * 返回 null 表示不是可识别的音频 JSON。
     */
    private byte[] parseJsonAudio(byte[] data) {
        try {
            JSONObject obj = new JSONObject(new String(data, "UTF-8"));
            JSONObject br = obj.optJSONObject("base_resp");
            if (br != null) {
                int sc = br.optInt("status_code", 0);
                if (sc != 0) {
                    throw new IllegalStateException("MiniMax 错误 " + sc + ": "
                            + br.optString("status_msg", ""));
                }
            }
            JSONObject dd = obj.optJSONObject("data");
            String audio = dd == null ? null : dd.optString("audio", null);
            if (audio == null || audio.isEmpty()) return null;
            return hexToBytes(audio);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Throwable t) {
            ctx.log("ai tts json 解析失败: " + t);
            return null;
        }
    }

    private static byte[] hexToBytes(String hex) {
        String s = hex.trim();
        int n = s.length();
        if ((n & 1) == 1) n--;
        byte[] out = new byte[n / 2];
        for (int i = 0; i < n; i += 2) {
            out[i / 2] = (byte) ((digit(s.charAt(i)) << 4) | digit(s.charAt(i + 1)));
        }
        return out;
    }

    private static int digit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return 0;
    }

    private File cacheDir() {
        try {
            Context app = ctx.hostApp();
            if (app != null) {
                File c = app.getCacheDir();
                if (c != null) return new File(c, "qxw_tts");
            }
        } catch (Throwable ignored) {
        }
        try {
            File f = ctx.filesDir();
            if (f != null) return new File(f, "qxw_tts");
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String extFor(String format) {
        if (format == null || format.isEmpty()) return "mp3";
        String f = format.toLowerCase(Locale.ROOT);
        if ("opus".equals(f)) return "ogg";
        return f;
    }

    // ---------------------------------------------------------------------
    // 播放
    // ---------------------------------------------------------------------

    private void playFile(final File f, final String format) {
        stopCurrent();
        if ("pcm".equalsIgnoreCase(format)) {
            playPcm(f);
            return;
        }
        try {
            MediaPlayer mp = new MediaPlayer();
            player = mp;
            mp.setDataSource(f.getAbsolutePath());
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer p) { p.start(); }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer p) {
                    try { p.release(); } catch (Throwable ignored) {}
                    if (player == p) player = null;
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer p, int what, int extraCode) {
                    toast("音频播放失败 " + what);
                    try { p.release(); } catch (Throwable ignored) {}
                    if (player == p) player = null;
                    return true;
                }
            });
            mp.prepareAsync();
        } catch (Throwable t) {
            toast("播放失败: " + t);
        }
    }

    /** OpenAI pcm：24kHz 单声道 16bit little-endian。 */
    private void playPcm(File f) {
        try {
            byte[] data = readFile(f);
            AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, 24000,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(data.length, 1024), AudioTrack.MODE_STATIC);
            track = t;
            t.write(data, 0, data.length);
            t.play();
        } catch (Throwable th) {
            toast("PCM 播放失败: " + th);
        }
    }

    private void stopCurrent() {
        try {
            if (player != null) {
                player.stop();
                player.release();
                player = null;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (track != null) {
                track.stop();
                track.release();
                track = null;
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------------
    // 工具
    // ---------------------------------------------------------------------

    private String cfg(String key, String def) {
        try {
            String v = ctx.getConfig(key, def);
            return v == null ? def : v;
        } catch (Throwable t) {
            return def;
        }
    }

    private static float pct(String s) {
        try {
            float v = Float.parseFloat(s.trim()) / 100f;
            if (v <= 0f) return 1f;
            return v;
        } catch (Throwable t) {
            return 1f;
        }
    }

    private static float clampRate(float v) {
        if (v < 0.1f) return 0.1f;
        if (v > 4.0f) return 4.0f;
        return v;
    }

    private void fail(String msg) {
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

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (in != null) {
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            } finally {
                try { in.close(); } catch (Throwable ignored) {}
            }
        }
        return bos.toByteArray();
    }

    private static byte[] readFile(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            return readAll(in);
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static String snippet(byte[] d) {
        try {
            String s = new String(d, "UTF-8");
            return s.length() > 200 ? s.substring(0, 200) : s;
        } catch (Throwable t) {
            return "";
        }
    }
}
