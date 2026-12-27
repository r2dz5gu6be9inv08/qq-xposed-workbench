package com.operit.qqxposed.workbench;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 极简缩略图加载器：m.qpic.cn 直链（QQ空间相册 thumb 字段自带），不带 cookie。
 * 内存 LruCache（按 KB 计） + 3 线程池 + 主线程回填；ImageView.tag 存 url 防串图。
 */
final class ImgLoader {

    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>(24 * 1024) {
                @Override protected int sizeOf(String k, Bitmap b) {
                    return b == null ? 0 : b.getByteCount() / 1024;
                }
            };
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ImgLoader() {}

    private static final String TAG = "QXWUI";

    /** qpic / photo.store.qq.com 的 http 直链一律改 https：targetSdk29 默认禁明文，http 图会直接 IOException。 */
    static String httpsUrl(String url) {
        if (url != null && url.startsWith("http://")) return "https://" + url.substring(7);
        return url;
    }

    static void load(final ImageView iv, final String rawUrl) {
        if (iv == null || rawUrl == null || rawUrl.isEmpty()) return;
        final String url = httpsUrl(rawUrl);
        iv.setTag(url);
        Bitmap hit = CACHE.get(url);
        if (hit != null) { iv.setImageBitmap(hit); return; }
        POOL.execute(new Runnable() {
            @Override public void run() {
                final Bitmap b = fetch(url, 320);
                if (b != null) CACHE.put(url, b);
                if (!url.equals(iv.getTag())) return;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (b != null && url.equals(iv.getTag())) iv.setImageBitmap(b);
                    }
                });
            }
        });
    }

    /** 大图（查看器用）：不限 320 缩略，按 maxPx 取。 */
    static void loadFull(final ImageView iv, final String rawUrl) {
        if (iv == null || rawUrl == null || rawUrl.isEmpty()) return;
        final String url = httpsUrl(rawUrl);
        iv.setTag(url);
        POOL.execute(new Runnable() {
            @Override public void run() {
                final Bitmap b = fetch(url, 1600);
                if (!url.equals(iv.getTag())) return;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (b != null && url.equals(iv.getTag())) iv.setImageBitmap(b);
                    }
                });
            }
        });
    }

    /** 偶发失败（网络抖动 / 进程刚被挂起）→ 重试 3 次，间隔递增。 */
    private static Bitmap fetch(String url, int maxPx) {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (attempt > 0) {
                try { Thread.sleep(400L * attempt); } catch (InterruptedException ignored) {}
            }
            Bitmap b = fetchOnce(url, maxPx);
            if (b != null) return b;
        }
        return null;
    }

    private static Bitmap fetchOnce(String url, int maxPx) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            int rc = c.getResponseCode();
            if (rc / 100 != 2) {
                Log.w(TAG, "img http " + rc + " " + url);
                return null;
            }
            byte[] data = readAll(c.getInputStream());
            if (data == null || data.length == 0) {
                Log.w(TAG, "img empty body " + url);
                return null;
            }

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int max = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (max / sample > maxPx) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (b == null) Log.w(TAG, "img decode null " + bounds.outWidth + "x" + bounds.outHeight
                    + " bytes=" + data.length + " ct=" + c.getContentType() + " " + url);
            return b;
        } catch (Throwable t) {
            Log.w(TAG, "img fail " + t + " " + url);
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }
}
