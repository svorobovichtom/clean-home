package com.gathin.tvhome;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.media.tv.TvContract;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Полосы под доком из TvProvider: «Продолжить» (WatchNextPrograms) и новинки одного приложения (PreviewPrograms
 * его первого канала). Чужие строки видны только с READ_TV_LISTINGS, а это «опасное» разрешение — выдаётся по adb:
 *
 *   adb shell pm grant com.gathin.tvhome android.permission.READ_TV_LISTINGS
 *
 * Без него TvProvider отдаёт только наши строки, то есть ничего, и полос просто нет.
 * Условие выборки TvProvider не принимает (SecurityException), поэтому всё фильтруется здесь.
 */
final class CleanRows {
    static final String TAG = "CleanRows";

    static final class Program {
        String title, sub, badge, art, intentUri, pkg;
        /** «осталось 42 мин» отдельно от sub: на узком постере это вторая строка. */
        String left;
        float progress;
        /** Обложка вертикальная (постер сериала): в «Продолжить» карточка 160×240 вместо 256×144. */
        boolean tall;
    }

    static final class Row {
        String title;
        boolean poster;
        final List<Program> items = new ArrayList<>();
    }

    interface Listener {
        void rows(Row cont, Row fresh);
    }

    private static final int CONT_MAX = 12, NEW_MAX = 20;
    // Только нужные столбцы: TvProvider Philips со всеми столбцами (null) падает — «no such column: split_id».
    private static final String[] WATCH_NEXT_COLS = {"package_name", "title", "episode_title", "watch_next_type",
            "last_playback_position_millis", "duration_millis", "season_display_number", "episode_display_number",
            "type", "thumbnail_uri", "poster_art_uri", "intent_uri", "last_engagement_time_utc_millis", "browsable"};
    private static final String[] CHANNEL_COLS = {"_id", "type", "browsable", "package_name", "display_name"};
    private static final String[] PREVIEW_COLS = {"_id", "channel_id", "browsable", "title", "package_name",
            "intent_uri", "poster_art_uri", "thumbnail_uri", "poster_art_aspect_ratio", "weight"};
    // TvContract: тип «Смотреть дальше» и соотношения сторон обложки
    private static final int WN_CONTINUE = 0, WN_NEXT = 1, WN_NEW = 2, WN_WATCHLIST = 3;
    private static final int AR_2_3 = 4, AR_POSTER = 5;

    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable reload = this::reload;
    private final ContentObserver observer;
    private boolean watching;
    private String lastSig = "";

    CleanRows(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
        observer = new ContentObserver(main) {
            @Override
            public void onChange(boolean selfChange) {
                main.removeCallbacks(reload);
                main.postDelayed(reload, 1500);
            }
        };
    }

    void start() {
        CleanResume.setOnChange(() -> {
            main.removeCallbacks(reload);
            main.postDelayed(reload, 1500);
        });
        if (!watching) {
            ContentResolver r = ctx.getContentResolver();
            try {
                r.registerContentObserver(TvContract.WatchNextPrograms.CONTENT_URI, true, observer);
                r.registerContentObserver(TvContract.PreviewPrograms.CONTENT_URI, true, observer);
                r.registerContentObserver(TvContract.Channels.CONTENT_URI, true, observer);
                watching = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "observer: " + e);
            }
        }
        reload();
    }

    void stop() {
        CleanResume.setOnChange(null);
        main.removeCallbacks(reload);
        if (watching) ctx.getContentResolver().unregisterContentObserver(observer);
        watching = false;
    }

    void shutdown() {
        stop();
        worker.shutdownNow();
    }

    boolean permitted() {
        return ctx.checkSelfPermission("android.permission.READ_TV_LISTINGS") == PackageManager.PERMISSION_GRANTED;
    }

    void reload() {
        worker.execute(() -> {
            Row cont = null, fresh = null;
            try {
                cont = watchNext();
            } catch (RuntimeException e) {
                Log.w(TAG, "watch next: " + e);
            }
            try {
                fresh = preview();
            } catch (RuntimeException e) {
                Log.w(TAG, "preview: " + e);
            }
            String sig = sig(cont) + "#" + sig(fresh);
            Log.i(TAG, "read: permitted=" + permitted() + " cont=" + size(cont) + " new=" + size(fresh)
                    + (fresh != null ? " «" + fresh.title + "»" : ""));
            if (sig.equals(lastSig)) return;
            lastSig = sig;
            Row c = cont, f = fresh;
            main.post(() -> listener.rows(c, f));
        });
    }

    private static int size(Row r) {
        return r == null ? 0 : r.items.size();
    }

    private static String sig(Row r) {
        if (r == null) return "";
        StringBuilder b = new StringBuilder(r.title).append(r.poster);
        for (Program p : r.items) {
            b.append('|').append(p.title).append(p.sub).append(p.left).append(p.badge).append(p.art).append(p.tall).append(Math.round(p.progress * 100));
        }
        return b.toString();
    }

    // ---- «Продолжить» ----

    private Row watchNext() {
        List<Object[]> found = new ArrayList<>();
        try (Cursor c = query(TvContract.WatchNextPrograms.CONTENT_URI, WATCH_NEXT_COLS)) {
            Col col = c == null ? null : new Col(c);
            while (c != null && c.moveToNext()) {
                if (col.integer(c, "browsable", 1) == 0) continue;
                Program p = new Program();
                p.pkg = col.str(c, "package_name");
                String show = col.str(c, "title");
                String ep = col.str(c, "episode_title");
                p.title = show != null ? show : ep;
                if (p.title == null) continue;
                int type = col.integer(c, "watch_next_type", WN_CONTINUE);
                long pos = col.lng(c, "last_playback_position_millis"), dur = col.lng(c, "duration_millis");
                long engaged = col.lng(c, "last_engagement_time_utc_millis");
                String why = skipReason(type, pos, engaged);
                Log.i(TAG, "watch next " + p.pkg + " type=" + type + " pos=" + pos + " dur=" + dur
                        + " age=" + (engaged > 0 ? (System.currentTimeMillis() - engaged) / 3_600_000 + "h" : "?")
                        + (why == null ? " show" : " skip: " + why));
                if (why != null) continue;
                String season = col.str(c, "season_display_number"), episode = col.str(c, "episode_display_number");
                int programType = col.integer(c, "type", -1);
                StringBuilder sub = new StringBuilder();
                if (season != null && episode != null) sub.append(ctx.getString(R.string.clean_season_episode, season, episode));
                else if (episode != null) sub.append(ctx.getString(R.string.clean_episode, episode));
                else if (ep != null && show != null && !ep.equals(show)) sub.append(ep);
                else if (programType == TvContract.PreviewPrograms.TYPE_MOVIE) sub.append(ctx.getString(R.string.clean_movie));
                if (type == WN_CONTINUE && dur > 0 && pos > 0 && pos < dur) {
                    p.progress = pos / (float) dur;
                    p.left = ctx.getString(R.string.clean_left, minutes(dur - pos));
                } else if (type == WN_NEXT) p.badge = ctx.getString(R.string.clean_next_episode);
                else if (type == WN_NEW) p.badge = ctx.getString("1".equals(episode) ? R.string.clean_new_season : R.string.clean_new_episode);
                else if (type == WN_WATCHLIST && sub.length() == 0) sub.append(ctx.getString(R.string.clean_watchlist));
                p.sub = sub.toString();
                String thumb = col.str(c, "thumbnail_uri"), poster = col.str(c, "poster_art_uri");
                p.art = thumb != null ? thumb : poster;
                p.intentUri = col.str(c, "intent_uri");
                found.add(new Object[]{engaged, p});
            }
        }
        // То, что лаунчер запомнил сам (CleanResume): приложения без Watch Next.
        for (CleanResume.Item it : CleanResume.load(ctx)) {
            boolean dup = false;
            for (Object[] o : found) {
                Program q = (Program) o[1];
                if (it.pkg.equals(q.pkg) && it.title.equals(q.title)) dup = true;
            }
            if (dup) continue;
            Program p = new Program();
            p.pkg = it.pkg;
            p.title = it.title;
            p.art = it.art;
            p.tall = tallFile(it.art);
            p.progress = it.dur > 0 ? it.pos / (float) it.dur : 0f;
            StringBuilder sub = new StringBuilder();
            if (it.sub != null) sub.append(it.sub);
            if (it.dur > it.pos) p.left = ctx.getString(R.string.clean_left, minutes(it.dur - it.pos));
            p.sub = sub.toString();
            Log.i(TAG, "resume " + it.pkg + " «" + it.title + "» " + p.sub + " art=" + it.art);
            found.add(new Object[]{it.when, p});
        }
        if (found.isEmpty()) return null;
        Collections.sort(found, (a, b) -> Long.compare((Long) b[0], (Long) a[0]));
        Row r = new Row();
        r.title = ctx.getString(R.string.clean_continue);
        for (Object[] o : found) {
            if (r.items.size() >= CONT_MAX) break;
            r.items.add((Program) o[1]);
        }
        return r;
    }

    /** Обложка, сохранённая лаунчером (file://), выше своей ширины. Читаются только размеры. */
    private static boolean tallFile(String uri) {
        if (uri == null || !uri.startsWith("file://")) return false;
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeFile(uri.substring(7), o);
        return o.outHeight > o.outWidth && o.outWidth > 0;
    }

    private static final long STALE_MS = 30L * 24 * 3_600_000;

    /**
     * «Продолжить» — только то, что начали смотреть на этом телевизоре. Приложения кладут в Watch Next и
     * рекламу: «в списке», «новое у тех, на кого подписан» (Twitch без единого просмотра). Поэтому:
     * список желаемого не показываем, «продолжить» — только с позицией, всё старше 30 дней — нет.
     * «Следующая/новая серия» остаются: их кладут после досмотренной серии.
     */
    private static String skipReason(int type, long pos, long engaged) {
        if (type == WN_WATCHLIST) return "watchlist";
        if (type == WN_CONTINUE && pos <= 0) return "not started";
        if (engaged > 0 && System.currentTimeMillis() - engaged > STALE_MS) return "stale";
        return null;
    }

    /** Сначала только нужные столбцы; если этой версии TvProvider какого-то не хватает — все. */
    private Cursor query(android.net.Uri uri, String[] cols) {
        try {
            return ctx.getContentResolver().query(uri, cols, null, null, null);
        } catch (android.database.sqlite.SQLiteException | IllegalArgumentException e) {
            Log.w(TAG, uri.getLastPathSegment() + ": " + e.getMessage());
            return ctx.getContentResolver().query(uri, null, null, null, null);
        }
    }

    private String minutes(long ms) {
        long m = Math.max(1, Math.round(ms / 60000.0));
        if (m < 60) return ctx.getString(R.string.clean_min, m);
        return m % 60 > 0 ? ctx.getString(R.string.clean_h_min, m / 60, m % 60) : ctx.getString(R.string.clean_h, m / 60);
    }

    // ---- новинки ----

    /** Канал из приложения, которое открывали последним (среди тех, у кого есть каналы с программами). */
    private Row preview() {
        Map<Long, String[]> channels = new HashMap<>();   // id → {пакет, название}
        try (Cursor c = query(TvContract.Channels.CONTENT_URI, CHANNEL_COLS)) {
            if (c == null) return null;
            Col col = new Col(c);
            while (c.moveToNext()) {
                if (!TvContract.Channels.TYPE_PREVIEW.equals(col.str(c, "type"))) continue;
                if (col.integer(c, "browsable", 1) == 0) continue;
                channels.put(col.lng(c, "_id"), new String[]{col.str(c, "package_name"), col.str(c, "display_name")});
            }
        }
        Log.i(TAG, "preview channels: " + channels.size());
        if (channels.isEmpty()) return null;
        Map<Long, List<Object[]>> byChannel = new HashMap<>();
        Map<Long, int[]> ratios = new HashMap<>();
        try (Cursor c = query(TvContract.PreviewPrograms.CONTENT_URI, PREVIEW_COLS)) {
            if (c == null) return null;
            Col col = new Col(c);
            while (c.moveToNext()) {
                long ch = col.lng(c, "channel_id");
                if (!channels.containsKey(ch) || col.integer(c, "browsable", 1) == 0) continue;
                Program p = new Program();
                p.title = col.str(c, "title");
                if (p.title == null) continue;
                p.pkg = col.str(c, "package_name");
                p.intentUri = col.str(c, "intent_uri");
                String poster = col.str(c, "poster_art_uri"), thumb = col.str(c, "thumbnail_uri");
                int ar = col.integer(c, "poster_art_aspect_ratio", -1);
                boolean tall = ar == AR_2_3 || ar == AR_POSTER;
                p.art = poster != null ? poster : thumb;
                p.sub = "";
                int[] votes = ratios.get(ch);
                if (votes == null) ratios.put(ch, votes = new int[2]);
                votes[tall ? 1 : 0]++;
                List<Object[]> l = byChannel.get(ch);
                if (l == null) byChannel.put(ch, l = new ArrayList<>());
                l.add(new Object[]{col.integer(c, "weight", 0), col.lng(c, "_id"), p});
            }
        }
        long best = -1, bestWhen = Long.MIN_VALUE;
        for (Map.Entry<Long, List<Object[]>> e : byChannel.entrySet()) {
            String pkg = channels.get(e.getKey())[0];
            long when = pkg == null ? 0 : LastOpened.get(ctx, pkg);
            // при равной давности — канал, заведённый раньше (обычно главный у приложения)
            if (when > bestWhen || (when == bestWhen && e.getKey() < best)) {
                best = e.getKey();
                bestWhen = when;
            }
        }
        if (best < 0) return null;
        List<Object[]> l = byChannel.get(best);
        Collections.sort(l, (a, b) -> {
            int w = Integer.compare((Integer) b[0], (Integer) a[0]);
            return w != 0 ? w : Long.compare((Long) a[1], (Long) b[1]);
        });
        Row r = new Row();
        String[] ch = channels.get(best);
        String app = appLabel(ch[0]);
        r.title = app != null && ch[1] != null ? app + " · " + ch[1] : ch[1] != null ? ch[1] : app != null ? app : ctx.getString(R.string.clean_new_releases);
        int[] votes = ratios.get(best);
        r.poster = votes != null && votes[1] > votes[0];
        for (Object[] o : l) {
            if (r.items.size() >= NEW_MAX) break;
            r.items.add((Program) o[2]);
        }
        return r;
    }

    /** Имя приложения для заголовка ряда: как на плитке — сначала app_labels из config.xml, потом своё. */
    private String appLabel(String pkg) {
        if (pkg == null) return null;
        for (String l : ctx.getResources().getStringArray(R.array.app_labels)) {
            if (l.startsWith(pkg + "=")) return l.substring(pkg.length() + 1);
        }
        try {
            PackageManager pm = ctx.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** Столбцы по имени: у разных версий TvProvider набор разный, отсутствующий — значение по умолчанию. */
    private static final class Col {
        private final Cursor c;

        Col(Cursor c) {
            this.c = c;
        }

        String str(Cursor cur, String name) {
            int i = c.getColumnIndex(name);
            if (i < 0 || cur.isNull(i)) return null;
            String s = cur.getString(i);
            return s == null || s.trim().isEmpty() ? null : s.trim();
        }

        long lng(Cursor cur, String name) {
            int i = c.getColumnIndex(name);
            return i < 0 || cur.isNull(i) ? 0 : cur.getLong(i);
        }

        int integer(Cursor cur, String name, int def) {
            int i = c.getColumnIndex(name);
            return i < 0 || cur.isNull(i) ? def : cur.getInt(i);
        }
    }
}
