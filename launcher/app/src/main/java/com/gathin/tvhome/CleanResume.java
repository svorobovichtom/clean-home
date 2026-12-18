package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * «Досмотреть» для приложений, которые не пишут Watch Next (некоторые сторонние клиенты): лаунчер сам запоминает, что
 * играло в медиасеансе, — название, серию, обложку, позицию. Только видео: длительность от 10 минут, так что
 * музыка сюда не попадает. Одна запись на «приложение + название»: у сериала остаётся последняя серия.
 * Досмотренное (95 %) убирается, всё старше 30 дней — тоже.
 *
 * Пишут сюда CleanNowPlaying (всегда, пока включён доступ к уведомлениям) и CleanMedia (когда лаунчер на экране).
 */
final class CleanResume {
    static final String TAG = "CleanResume";

    static final class Item {
        String pkg, title, sub, art;
        long pos, dur, when;
    }

    private static final String PREFS = "clean_resume", KEY = "items";
    private static final long MIN_DURATION = 10 * 60_000L, STALE_MS = 30L * 24 * 3_600_000;
    private static final int MAX_ITEMS = 6;
    private static final Pattern EPISODE = Pattern.compile(
            "(?:сезон|season)\\s*(\\d+)\\D{1,8}?(?:эпизод|серия|episode)\\s*(\\d+)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Кто-то из лаунчера хочет знать об изменениях (CleanRows перечитывает полосу). */
    private static volatile Runnable onChange;

    private CleanResume() {}

    static void setOnChange(Runnable r) {
        onChange = r;
    }

    /** Запомнить состояние сеанса, если это видео с позицией. */
    static synchronized void record(Context ctx, MediaController c) {
        try {
            String pkg = c.getPackageName();
            if (pkg == null || pkg.equals(ctx.getPackageName()) || pkg.startsWith("org.droidtv.")) return;
            MediaMetadata m = c.getMetadata();
            PlaybackState s = c.getPlaybackState();
            if (m == null || s == null) return;
            String title = str(m, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            long dur = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
            if (title == null || dur < MIN_DURATION) return;
            long pos = s.getPosition();
            if (s.getState() == PlaybackState.STATE_PLAYING && s.getLastPositionUpdateTime() > 0) {
                pos += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
            }
            if (pos <= 0) return;

            List<Item> items = load(ctx);
            Item it = null;
            for (Item i : items) if (i.pkg.equals(pkg) && i.title.equals(title)) it = i;
            boolean done = pos >= dur * 0.95;
            // Ряд перечитываем, только если на карточке что-то поменяется: новая запись или серия, обложка,
            // «осталось N мин», порядок. Иначе каждое событие плеера (и подключение к нему) — лишнее чтение.
            boolean visible = true;
            if (done) {
                if (it == null) return;
                items.remove(it);
                Log.i(TAG, "finished " + pkg + " «" + title + "»");
            } else {
                boolean created = it == null, wasFirst = !items.isEmpty() && items.get(0) == it;
                long oldPos = created ? -1 : it.pos;
                String oldArt = created ? null : it.art, oldSub = created ? null : it.sub;
                if (created) {
                    it = new Item();
                    it.pkg = pkg;
                    it.title = title;
                    items.add(it);
                }
                String sub = episode(ctx, str(m, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ARTIST));
                boolean newEpisode = it.art == null || (sub != null && !sub.equals(it.sub));
                it.sub = sub;
                it.pos = Math.min(pos, dur);
                it.dur = dur;
                it.when = System.currentTimeMillis();
                // Обложку берём картинкой из сеанса (она уже загружена плеером, сеть не нужна) и кладём в файл —
                // только для новой серии, не на каждое событие плеера. Нет картинки — адрес обложки.
                boolean noFile = it.art == null || !it.art.startsWith("file:");
                String art = newEpisode || noFile ? saveBitmap(ctx, pkg, title, m) : null;
                if (art == null && (it.art == null || !it.art.startsWith("file:"))) {
                    art = str(m, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI);
                }
                if (newEpisode || noFile && art != null) Log.i(TAG, pkg + " «" + title + "» " + sub + " keys=" + m.keySet() + " art=" + art);
                if (art != null) it.art = art;
                visible = created || !wasFirst || Math.abs(it.pos - oldPos) >= 60_000
                        || !java.util.Objects.equals(oldArt, it.art) || !java.util.Objects.equals(oldSub, it.sub);
            }
            save(ctx, items);
            Runnable r = onChange;
            if (r != null && visible) r.run();
        } catch (RuntimeException e) {
            Log.w(TAG, "record: " + e);
        }
    }

    /** Свежие записи, новые первыми. */
    static synchronized List<Item> load(Context ctx) {
        List<Item> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(ctx).getString(KEY, "[]"));
            long now = System.currentTimeMillis();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Item it = new Item();
                it.pkg = o.getString("pkg");
                it.title = o.getString("title");
                it.sub = o.optString("sub", null);
                it.art = o.optString("art", null);
                it.pos = o.optLong("pos");
                it.dur = o.optLong("dur");
                it.when = o.optLong("when");
                if (now - it.when > STALE_MS) continue;
                out.add(it);
            }
        } catch (Exception e) {
            Log.w(TAG, "load: " + e);
        }
        out.sort((x, y) -> Long.compare(y.when, x.when));
        return out;
    }

    private static void save(Context ctx, List<Item> items) {
        items.sort((x, y) -> Long.compare(y.when, x.when));
        List<Item> kept = items.size() > MAX_ITEMS ? new ArrayList<>(items.subList(0, MAX_ITEMS)) : items;
        JSONArray a = new JSONArray();
        try {
            for (Item it : kept) {
                a.put(new JSONObject().put("pkg", it.pkg).put("title", it.title).put("sub", it.sub)
                        .put("art", it.art).put("pos", it.pos).put("dur", it.dur).put("when", it.when));
            }
        } catch (Exception e) {
            Log.w(TAG, "save: " + e);
            return;
        }
        prefs(ctx).edit().putString(KEY, a.toString()).apply();
        cleanArt(ctx, kept);
    }

    /** «Сезон 6 - Эпизод 22» → «С6 · Э22» (S6 · E22); остальное как есть. */
    static String episode(Context ctx, String s) {
        if (s == null || s.trim().isEmpty()) return null;
        Matcher mt = EPISODE.matcher(s);
        return mt.find() ? ctx.getString(R.string.clean_season_episode, mt.group(1), mt.group(2)) : s.trim();
    }

    private static String str(MediaMetadata m, String... keys) {
        for (String k : keys) {
            String v = m.getString(k);
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return null;
    }

    /** Обложка пришла картинкой, без адреса: кладём её в файл, CleanArt читает file://. */
    private static String saveBitmap(Context ctx, String pkg, String title, MediaMetadata m) {
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (b == null) return null;
        File f = artFile(ctx, pkg, title);
        try (FileOutputStream out = new FileOutputStream(f)) {
            b.compress(Bitmap.CompressFormat.JPEG, 85, out);
            return "file://" + f.getAbsolutePath();
        } catch (Exception e) {
            Log.w(TAG, "art: " + e);
            return null;
        }
    }

    private static File artFile(Context ctx, String pkg, String title) {
        File dir = new File(ctx.getFilesDir(), "resume");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, Integer.toHexString((pkg + "|" + title).hashCode()) + ".jpg");
    }

    /** Файлы обложек тех записей, которых больше нет. */
    private static void cleanArt(Context ctx, List<Item> kept) {
        File[] files = new File(ctx.getFilesDir(), "resume").listFiles();
        if (files == null) return;
        List<String> keep = new ArrayList<>();
        for (Item it : kept) keep.add(artFile(ctx, it.pkg, it.title).getName());
        for (File f : files) {
            if (!keep.contains(f.getName())) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
