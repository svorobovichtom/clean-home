package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Обложки карточек «Продолжить» и новинок: content://, android.resource://, file:// и https://.
 * Простой http не грузим (в приложении нет исключения для открытого трафика): пробуем тот же адрес по https,
 * не вышло — карточка остаётся с названием на тёмной плашке.
 */
final class CleanArt {
    interface Done {
        void art(Bitmap b);
    }

    private static final int MAX_BYTES = 8 << 20;

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(24 << 20) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    CleanArt(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    /** Картинка в ImageView: если вид за это время получил другую обложку, старый ответ отбрасывается. */
    void into(ImageView v, String uri, int w, int h, Done done) {
        v.setTag(R.id.clean_art_uri, uri);
        if (uri == null || uri.isEmpty()) return;
        String key = uri + '@' + w + 'x' + h;
        Bitmap hit = cache.get(key);
        if (hit != null) {
            v.setImageBitmap(hit);
            if (done != null) done.art(hit);
            return;
        }
        pool.execute(() -> {
            Bitmap b = load(uri, w, h);
            if (b != null) cache.put(key, b);
            main.post(() -> {
                if (!uri.equals(v.getTag(R.id.clean_art_uri)) || b == null) return;
                v.setImageBitmap(b);
                if (done != null) done.art(b);
            });
        });
    }

    void shutdown() {
        pool.shutdownNow();
        cache.evictAll();
    }

    private Bitmap load(String uri, int w, int h) {
        byte[] data = null;
        if (uri.startsWith("http://")) {
            // Сначала тот же адрес по https; простой http — только для хостов, которым его разрешил
            // network_security_config (в этой сборке таких нет).
            data = bytes("https://" + uri.substring(7));
            if (data == null && cleartextAllowed(uri)) data = bytes(uri, true);
        } else {
            data = bytes(uri);
        }
        if (data == null) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int sample = 1;
        while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try {
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    private static boolean cleartextAllowed(String uri) {
        try {
            String host = Uri.parse(uri).getHost();
            return host != null && android.security.NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host);
        } catch (Exception e) {
            return false;
        }
    }

    private byte[] bytes(String uri) {
        return bytes(uri, false);
    }

    private byte[] bytes(String uri, boolean cleartext) {
        InputStream in = null;
        HttpURLConnection c = null;
        try {
            if (uri.startsWith("https://") || cleartext && uri.startsWith("http://")) {
                c = (HttpURLConnection) new URL(uri).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setInstanceFollowRedirects(true);
                if (c.getResponseCode() / 100 != 2) {
                    android.util.Log.w("CleanArt", "http " + c.getResponseCode() + " " + uri);
                    return null;
                }
                in = c.getInputStream();
            } else if (uri.startsWith("http://")) {
                return null;
            } else {
                in = ctx.getContentResolver().openInputStream(Uri.parse(uri));
            }
            if (in == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16 << 10];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BYTES) return null;
            }
            return out.toByteArray();
        } catch (Exception | OutOfMemoryError e) {
            android.util.Log.w("CleanArt", e.getClass().getSimpleName() + " " + uri);
            return null;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
            if (c != null) c.disconnect();
        }
    }
}
