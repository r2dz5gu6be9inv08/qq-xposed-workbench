package com.operit.qqxposed.workbench;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * QQ空间导出：说说 + 每条说说自己的图片/视频 → 可直接打开看的文件夹（另附同名 zip）。
 *
 * 目录 /sdcard/Download/QQ空间_<uin>/
 *   说说.html / 说说.json / 资料.md / avatar.jpg
 *   media/01_83a028/01.jpg …
 *
 * 数据源：/sdcard/qqxw/data/qzone_mood_<uin>.json（items[].media 是 plugin 从
 * single_feed key 5 里解析出来的每条说说自己的媒体）。
 */
final class QzoneExport {

    interface Cb {
        void onProgress(int done, int total);
        void onDone(String dir, String zip, int ok, int fail);
        void onError(String message);
    }

    private static final String DL = "/sdcard/Download";
    private static final SimpleDateFormat FMT = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
    private static final SimpleDateFormat FMT_FILE = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault());

    private QzoneExport() {}

    static String dirOf(String uin) { return DL + "/QQ空间_" + uin; }

    // ------------------------------------------------------------ entry

    static void exportAll(final Context c, final String uin, final Cb cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    doAll(c, uin == null || uin.isEmpty() ? "self" : uin, cb);
                } catch (Throwable t) {
                    if (cb != null) cb.onError(String.valueOf(t));
                }
            }
        }, "qxw-qzone-export").start();
    }

    static void exportOne(final Context c, final String uin, final JSONObject item, final Cb cb) {
        try {
            String u = uin == null || uin.isEmpty() ? "self" : uin;
            long t = item == null ? 0L : item.optLong("time", 0L);
            String text = item == null ? "" : item.optString("text", "");
            File dir = new File(DL);
            if (!dir.exists()) dir.mkdirs();
            String stamp = FMT_FILE.format(new Date(t > 0 ? t * 1000L : System.currentTimeMillis()));
            File f = new File(dir, "QQ说说_" + u + "_" + stamp + ".txt");
            String body = (t > 0 ? FMT.format(new Date(t * 1000L)) + "\n" : "") + text + "\n";
            OutputStream out = new FileOutputStream(f);
            try {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            if (cb != null) cb.onDone(f.getAbsolutePath(), null, 1, 0);
        } catch (Throwable t) {
            if (cb != null) cb.onError(String.valueOf(t));
        }
    }

    // ------------------------------------------------------------ export all

    /** 说说来源：feed 的 items + taotao CGI 补的 extraItems；纯图说说（无正文有 media）也要算。按 time 去重。 */
    private static void collectMoods(List<JSONObject> out, java.util.Set<Long> seen, JSONArray arr) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            JSONArray md = o.optJSONArray("media");
            boolean hasMedia = md != null && md.length() > 0;
            if (o.optString("text", "").isEmpty() && !hasMedia) continue;
            long t = o.optLong("time", 0L);
            if (t > 0 && !seen.add(t)) continue;
            out.add(o);
        }
    }

    private static void doAll(Context c, String uin, Cb cb) throws Exception {
        JSONObject moodRoot = SignStore.readUinOf(c, "qzone_mood", uin);
        JSONArray moods = moodRoot == null ? new JSONArray() : safe(moodRoot.optJSONArray("items"));
        JSONObject vj = SignStore.readJson(c, "qzone_visitor_" + uin);
        JSONArray visitors = vj == null ? new JSONArray() : safe(vj.optJSONArray("items"));
        JSONObject mj0 = SignStore.readJson(c, "qzone_message_" + uin);
        JSONArray messages = mj0 == null ? new JSONArray() : safe(mj0.optJSONArray("items"));
        JSONObject sigRoot = SignStore.readUinOf(c, "signature_history", uin);
        // 导出前统一解码 [em]e123[/em] → emoji（和详情页同一套码表）
        if (moodRoot != null) PanelI18n.decodeEmojiIn(c, moodRoot);
        if (vj != null) PanelI18n.decodeEmojiIn(c, vj);
        if (mj0 != null) PanelI18n.decodeEmojiIn(c, mj0);
        if (sigRoot != null) PanelI18n.decodeEmojiIn(c, sigRoot);
        String signature = "";
        if (sigRoot != null) {
            JSONArray si = sigRoot.optJSONArray("items");
            if (si != null && si.length() > 0) {
                JSONObject o = si.optJSONObject(0);
                if (o != null) signature = o.optString("text", "");
            }
        }

        List<JSONObject> moodList = new ArrayList<JSONObject>();
        java.util.Set<Long> seenTime = new java.util.LinkedHashSet<Long>();
        collectMoods(moodList, seenTime, moods);
        // extraItems（taotao CGI 补的几百条）以前被漏掉 →「导出不全」
        collectMoods(moodList, seenTime, moodRoot == null ? null : moodRoot.optJSONArray("extraItems"));
        Collections.sort(moodList, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                long ta = a.optLong("time", 0L), tb = b.optLong("time", 0L);
                if (ta == tb) return 0;
                return ta > tb ? -1 : 1;
            }
        });

        int totalMedia = 0;
        for (JSONObject o : moodList) {
            JSONArray md = o.optJSONArray("media");
            if (md != null) totalMedia += md.length();
        }
        int total = 1 + totalMedia;
        int done = 0;

        File dir = new File(dirOf(uin));
        deleteRec(dir);
        if (!dir.mkdirs() && !dir.isDirectory()) throw new Exception("无法创建目录 " + dir);
        File mediaDir = new File(dir, "media");
        mediaDir.mkdirs();

        String avatarName = fetch("https://q1.qlogo.cn/g?b=qq&nk=" + uin + "&s=640", dir, "avatar");
        done++;
        if (cb != null) cb.onProgress(done, total);
        int ok = avatarName != null ? 1 : 0;
        int fail = avatarName != null ? 0 : 1;

        int photoN = 0, videoN = 0;
        JSONArray moodJson = new JSONArray();

        for (int i = 0; i < moodList.size(); i++) {
            JSONObject o = moodList.get(i);
            String feedskey = o.optString("feedskey", "");
            String fid = feedIdOf(feedskey);
            String shortId = fid.length() >= 6 ? fid.substring(0, 6) : (fid.isEmpty() ? "xxxx" : fid);
            String folderName = pad2(i + 1) + "_" + shortId;
            File fdir = null;

            JSONObject mj = new JSONObject();
            mj.put("time", o.optLong("time", 0L));
            mj.put("timeText", timeText(o.optLong("time", 0L)));
            mj.put("text", o.optString("text", ""));
            mj.put("feedskey", feedskey);

            JSONArray md = o.optJSONArray("media");
            JSONArray mjMedia = new JSONArray();
            if (md != null && md.length() > 0) {
                if (fdir == null) { fdir = new File(mediaDir, folderName); fdir.mkdirs(); }
                int seq = 0;
                for (int j = 0; j < md.length(); j++) {
                    JSONObject m = md.optJSONObject(j);
                    if (m == null) continue;
                    boolean video = "video".equals(m.optString("type", ""));
                    String url = m.optString("url", "");
                    String base = (video ? "v" : "p") + pad2(++seq);
                    String name = url.isEmpty() ? null : fetch(url, fdir, base);
                    JSONObject mm = new JSONObject();
                    mm.put("type", video ? "video" : "photo");
                    mm.put("file", name == null ? "" : ("media/" + folderName + "/" + name));
                    mm.put("ok", name != null);
                    if (name != null) {
                        mm.put("bytes", new File(fdir, name).length());
                        if (video) videoN++; else photoN++;
                        ok++;
                    } else {
                        mm.put("url", url);
                        fail++;
                    }
                    mjMedia.put(mm);
                    done++;
                    if (cb != null) cb.onProgress(done, total);
                }
            }
            mj.put("media", mjMedia);
            moodJson.put(mj);
            done++;
            if (cb != null) cb.onProgress(done, total);
        }

        JSONObject meta = new JSONObject();
        meta.put("uin", uin);
        meta.put("exportedAt", System.currentTimeMillis());
        meta.put("signature", signature);
        JSONObject counts = new JSONObject();
        counts.put("mood", moodList.size());
        counts.put("photo", photoN);
        counts.put("video", videoN);
        counts.put("visitor", visitors.length());
        counts.put("message", messages.length());
        meta.put("counts", counts);
        meta.put("moods", moodJson);
        meta.put("visitors", visitors);
        meta.put("messages", messages);
        writeText(new File(dir, "说说.json"), meta.toString(2));

        writeText(new File(dir, "说说.html"), buildHtml(uin, signature, moodJson, messages));
        writeText(new File(dir, "资料.md"), buildMd(uin, signature, moodJson, photoN, videoN,
                visitors.length(), messages));

        String zip = dir.getAbsolutePath() + ".zip";
        zipDir(dir, zip);

        if (cb != null) cb.onDone(dir.getAbsolutePath(), zip, ok, fail);
    }

    /** feedskey 最后一段是 feedId 的 hex（ASCII）→ 解出 feedId。 */
    private static String feedIdOf(String feedskey) {
        try {
            if (feedskey == null || feedskey.isEmpty()) return "";
            String[] p = feedskey.split("_");
            String hex = p[p.length - 1];
            if (hex.length() < 6 || (hex.length() % 2) != 0) return "";
            byte[] b = new byte[hex.length() / 2];
            for (int i = 0; i < b.length; i++) {
                b[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            }
            String s = new String(b, StandardCharsets.US_ASCII);
            return s.matches("[0-9a-fA-F]+") ? s : "";
        } catch (Throwable t) {
            return "";
        }
    }

    // ------------------------------------------------------------ html

    private static final String STYLE =
            "<style>"
                    + ":root{color-scheme:light dark}"
                    + "*{box-sizing:border-box}"
                    + "body{margin:0 auto;padding:22px 16px 60px;max-width:760px;"
                    + "font:15px/1.65 -apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Microsoft YaHei',sans-serif;"
                    + "background:#f4f5f7;color:#16181d}"
                    + "h1{font-size:20px;margin:0 0 2px}"
                    + ".sub{color:#8a909c;font-size:13px}"
                    + ".mood{background:#fff;border:1px solid #e6e8ee;border-radius:14px;padding:14px 16px;margin:12px 0}"
                    + ".mood .t{font-size:12px;color:#8a909c;margin-bottom:6px}"
                    + ".mood .x{white-space:pre-wrap;word-break:break-word}"
                    + ".grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(110px,1fr));gap:6px;margin-top:10px}"
                    + ".grid a{display:block}"
                    + ".grid img{width:100%;aspect-ratio:1;object-fit:cover;border-radius:8px;display:block;background:#e8eaee}"
                    + "video{width:100%;border-radius:10px;background:#000;display:block;margin-top:10px}"
                    + ".miss{color:#b3261e;font-size:13px;word-break:break-all}"
                    + "@media(prefers-color-scheme:dark){"
                    + "body{background:#101216;color:#e6e8ee}"
                    + ".mood{background:#1a1d23;border-color:#262a32}"
                    + ".sub,.mood .t{color:#8b93a3}.grid img{background:#22262d}}"
                    + "</style>";

    private static String buildHtml(String uin, String signature, JSONArray moods, JSONArray messages) {
        int photo = 0, video = 0;
        for (int i = 0; i < moods.length(); i++) {
            JSONObject o = moods.optJSONObject(i);
            JSONArray md = o == null ? null : o.optJSONArray("media");
            if (md == null) continue;
            for (int j = 0; j < md.length(); j++) {
                JSONObject m = md.optJSONObject(j);
                if (m == null) continue;
                if ("video".equals(m.optString("type", ""))) video++; else if (m.optBoolean("ok", false)) photo++;
            }
        }
        StringBuilder h = new StringBuilder(1 << 16);
        h.append("<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>QQ空间 · ").append(esc(uin)).append("</title>")
                .append(STYLE).append("</head><body>")
                .append("<h1>").append(esc(uin)).append("</h1>");
        if (signature != null && !signature.isEmpty()) {
            h.append("<div class=\"sub\">").append(esc(signature)).append("</div>");
        }
        h.append("<div class=\"sub\">说说 ").append(moods.length())
                .append(" · 照片 ").append(photo)
                .append(" · 视频 ").append(video).append("</div>");

        for (int i = 0; i < moods.length(); i++) {
            JSONObject o = moods.optJSONObject(i);
            if (o == null) continue;
            h.append("<div class=\"mood\"><div class=\"t\">").append(esc(o.optString("timeText", "")))
                    .append("</div><div class=\"x\">").append(esc(o.optString("text", ""))).append("</div>");
            JSONArray md = o.optJSONArray("media");
            StringBuilder grid = new StringBuilder();
            StringBuilder vids = new StringBuilder();
            if (md != null) {
                for (int j = 0; j < md.length(); j++) {
                    JSONObject m = md.optJSONObject(j);
                    if (m == null) continue;
                    boolean isVideo = "video".equals(m.optString("type", ""));
                    boolean ok = m.optBoolean("ok", false);
                    String file = m.optString("file", "");
                    if (isVideo) {
                        if (ok) vids.append("<video controls preload=\"metadata\" src=\"")
                                .append(esc(file)).append("\"></video>");
                        else vids.append("<div class=\"miss\">视频下载失败</div>");
                    } else {
                        if (ok) grid.append("<a href=\"").append(esc(file)).append("\"><img loading=\"lazy\" src=\"")
                                .append(esc(file)).append("\" alt=\"\"></a>");
                        else grid.append("<div class=\"miss\">图片下载失败</div>");
                    }
                }
            }
            if (grid.length() > 0) h.append("<div class=\"grid\">").append(grid).append("</div>");
            if (vids.length() > 0) h.append(vids);
            h.append("</div>");
        }
        if (messages != null && messages.length() > 0) {
            h.append("<h2 style=\"font-size:16px;margin:22px 0 8px\">留言板 · ")
                    .append(messages.length()).append("</h2>");
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.optJSONObject(i);
                if (m == null) continue;
                String nm = m.optString("name", "");
                String ct = m.optString("content", "");
                h.append("<div class=\"mood\"><div class=\"t\">").append(esc(nm))
                        .append(m.optLong("time", 0L) > 0
                                ? " · " + esc(timeText(m.optLong("time", 0L))) : "")
                        .append("</div><div class=\"x\">").append(esc(ct)).append("</div>");
                JSONArray rl = m.optJSONArray("replies");
                if (rl != null) {
                    for (int j = 0; j < rl.length(); j++) {
                        JSONObject r = rl.optJSONObject(j);
                        if (r == null) continue;
                        String rc = r.optString("content", "");
                        if (rc.isEmpty()) continue;
                        String rn = r.optString("nick", "");
                        h.append("<div class=\"t\" style=\"margin-top:6px\">")
                                .append(esc(rn.isEmpty() ? rc : rn + "：" + rc)).append("</div>");
                    }
                }
                h.append("</div>");
            }
        }
        h.append("</body></html>");
        return h.toString();
    }

    private static String buildMd(String uin, String signature, JSONArray moods,
                                 int photoN, int videoN, int visitorN, JSONArray messages) {
        StringBuilder sb = new StringBuilder();
        sb.append("# QQ空间 · ").append(uin).append("\n\n");
        if (signature != null && !signature.isEmpty()) sb.append("签名：").append(signature).append("\n\n");
        sb.append("说说 ").append(moods.length())
                .append(" · 照片 ").append(photoN)
                .append(" · 视频 ").append(videoN)
                .append(" · 访客 ").append(visitorN)
                .append(" · 留言 ").append(messages == null ? 0 : messages.length()).append("\n\n");
        sb.append("导出：").append(FMT.format(new Date())).append("\n\n## 说说\n\n");
        for (int i = 0; i < moods.length(); i++) {
            JSONObject o = moods.optJSONObject(i);
            if (o == null) continue;
            String text = o.optString("text", "").replace("\n", "  \n");
            sb.append("- ").append(o.optString("timeText", "")).append("  ").append(text).append("\n");
        }
        if (messages != null && messages.length() > 0) {
            sb.append("\n## 留言板\n\n");
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.optJSONObject(i);
                if (m == null) continue;
                String nm = m.optString("name", "");
                String ct = m.optString("content", "").replace("\n", "  \n");
                long t = m.optLong("time", 0L);
                sb.append("- ").append(t > 0 ? timeText(t) + "  " : "")
                        .append(nm.isEmpty() ? "" : nm + "：").append(ct).append("\n");
                JSONArray rl = m.optJSONArray("replies");
                if (rl == null) continue;
                for (int j = 0; j < rl.length(); j++) {
                    JSONObject r = rl.optJSONObject(j);
                    if (r == null) continue;
                    String rc = r.optString("content", "");
                    if (rc.isEmpty()) continue;
                    String rn = r.optString("nick", "");
                    sb.append("    - ").append(rn.isEmpty() ? rc : rn + "：" + rc).append("\n");
                }
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ file / net

    private static JSONArray safe(JSONArray a) { return a == null ? new JSONArray() : a; }

    private static String pad2(int n) { return n < 10 ? ("0" + n) : String.valueOf(n); }

    private static String timeText(long sec) {
        return sec > 0 ? FMT.format(new Date(sec * 1000L)) : "";
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&" + "quot;");
    }

    private static void writeText(File f, String text) throws Exception {
        OutputStream out = new FileOutputStream(f);
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }
    }

    /** 下载 url 到 dir/base.<ext>，成功返回文件名（含扩展名），失败 null。 */
    private static String fetch(String url, File dir, String base) {
        if (url != null && url.startsWith("http://")) url = "https://" + url.substring(7); // targetSdk29 默认禁明文
        HttpURLConnection conn = null;
        FileOutputStream fo = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (conn.getResponseCode() / 100 != 2) return null;
            String ext = extOf(conn.getContentType(), url);
            File f = new File(dir, base + ext);
            InputStream in = conn.getInputStream();
            fo = new FileOutputStream(f);
            byte[] buf = new byte[16384];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) { fo.write(buf, 0, n); total += n; }
            fo.close(); fo = null;
            in.close();
            if (total <= 0) { f.delete(); return null; }
            return f.getName();
        } catch (Throwable t) {
            if (fo != null) try { fo.close(); } catch (Throwable ignored) {}
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String extOf(String contentType, String url) {
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (ct.contains("avif")) return ".avif";
        if (ct.contains("jpeg") || ct.contains("jpg")) return ".jpg";
        if (ct.contains("png")) return ".png";
        if (ct.contains("webp")) return ".webp";
        if (ct.contains("gif")) return ".gif";
        if (ct.contains("mp4") || ct.contains("video")) return ".mp4";
        String u = url == null ? "" : url.toLowerCase(Locale.ROOT);
        if (u.contains(".mp4")) return ".mp4";
        if (u.contains(".png")) return ".png";
        return ".jpg";
    }

    private static void zipDir(File dir, String zipPath) throws Exception {
        File zip = new File(zipPath);
        if (zip.exists()) zip.delete();
        ZipOutputStream zo = new ZipOutputStream(new FileOutputStream(zip));
        try {
            zipRec(zo, dir, dir.getName() + "/");
        } finally {
            zo.close();
        }
    }

    private static void zipRec(ZipOutputStream zo, File dir, String prefix) throws Exception {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                zo.putNextEntry(new ZipEntry(prefix + f.getName() + "/"));
                zo.closeEntry();
                zipRec(zo, f, prefix + f.getName() + "/");
            } else {
                zo.putNextEntry(new ZipEntry(prefix + f.getName()));
                InputStream in = new FileInputStream(f);
                try {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) zo.write(buf, 0, n);
                } finally {
                    in.close();
                }
                zo.closeEntry();
            }
        }
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs != null) for (File c : fs) deleteRec(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}