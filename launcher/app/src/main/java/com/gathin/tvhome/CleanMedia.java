package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * «Сейчас играет»: активный медиасеанс, который играет (музыка, подкаст). Видео-приложения на паузе
 * за лаунчером не показываем; исключение — сеанс, который поставили на паузу из самой капсулы,
 * чтобы той же кнопкой его можно было продолжить.
 */
final class CleanMedia implements MediaSessionManager.OnActiveSessionsChangedListener {
    static final String TAG = "CleanMedia";

    static final class Now {
        String pkg, title, artist;
        boolean playing;
        Drawable icon;
    }

    interface Listener {
        /** null — показывать нечего. */
        void media(Now now);
    }

    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ComponentName component;
    private final List<MediaController> controllers = new ArrayList<>();
    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            publish();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            publish();
        }

        @Override
        public void onSessionDestroyed() {
            publish();
        }
    };
    private MediaController current;
    private String heldPkg;   // поставлен на паузу из капсулы
    private boolean started;

    CleanMedia(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
        component = new ComponentName(this.ctx, CleanNowPlaying.class);
    }

    void start() {
        if (started) return;
        MediaSessionManager msm = ctx.getSystemService(MediaSessionManager.class);
        if (msm == null) return;
        try {
            msm.addOnActiveSessionsChangedListener(this, component, main);
            started = true;
            onActiveSessionsChanged(msm.getActiveSessions(component));
        } catch (SecurityException e) {
            // Слушатель не включён (см. CleanNowPlaying) — капсулы просто нет.
            Log.i(TAG, "no listener access");
            listener.media(null);
        }
    }

    void stop() {
        if (started) {
            MediaSessionManager msm = ctx.getSystemService(MediaSessionManager.class);
            if (msm != null) msm.removeOnActiveSessionsChangedListener(this);
        }
        started = false;
        for (MediaController c : controllers) c.unregisterCallback(callback);
        controllers.clear();
        current = null;
    }

    @Override
    public void onActiveSessionsChanged(List<MediaController> list) {
        for (MediaController c : controllers) c.unregisterCallback(callback);
        controllers.clear();
        if (list != null) {
            for (MediaController c : list) {
                String pkg = c.getPackageName();
                if (pkg == null || pkg.equals(ctx.getPackageName()) || pkg.startsWith("org.droidtv.")) continue;
                c.registerCallback(callback, main);
                controllers.add(c);
            }
        }
        publish();
    }

    /** OK на капсуле: пауза или продолжение. */
    void toggle() {
        if (current == null) return;
        PlaybackState s = current.getPlaybackState();
        if (s != null && playing(s.getState())) {
            heldPkg = current.getPackageName();
            current.getTransportControls().pause();
        } else {
            current.getTransportControls().play();
        }
    }

    /**
     * Пауза всему, что играет: перед сменой входа. Иначе приложение за плеером Philips продолжает звучать
     * поверх чёрного HDMI (так было с видеоклиентом, когда PS5 ещё спала).
     */
    void pauseAll() {
        MediaSessionManager msm = ctx.getSystemService(MediaSessionManager.class);
        if (msm == null) return;
        try {
            for (MediaController c : msm.getActiveSessions(component)) {
                PlaybackState s = c.getPlaybackState();
                if (s == null || !playing(s.getState())) continue;
                Log.i(TAG, "pause " + c.getPackageName());
                c.getTransportControls().pause();
            }
        } catch (SecurityException e) {
            Log.i(TAG, "pauseAll: no listener access");
        }
    }

    private void publish() {
        for (MediaController c : controllers) CleanResume.record(ctx, c);
        MediaController pick = null;
        for (MediaController c : controllers) {
            PlaybackState s = c.getPlaybackState();
            if (s == null || title(c) == null) continue;
            if (playing(s.getState())) { pick = c; break; }
            if (pick == null && s.getState() == PlaybackState.STATE_PAUSED && c.getPackageName().equals(heldPkg)) pick = c;
        }
        current = pick;
        if (pick == null) {
            heldPkg = null;
            listener.media(null);
            return;
        }
        Now n = new Now();
        n.pkg = pick.getPackageName();
        n.title = title(pick);
        MediaMetadata m = pick.getMetadata();
        if (m != null) {
            n.artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
            if (n.artist == null) n.artist = m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        }
        n.playing = playing(pick.getPlaybackState().getState());
        if (n.playing) heldPkg = null;
        try {
            n.icon = ctx.getPackageManager().getApplicationIcon(n.pkg);
        } catch (Exception ignored) {
        }
        listener.media(n);
    }

    private static boolean playing(int state) {
        return state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING;
    }

    private static String title(MediaController c) {
        MediaMetadata m = c.getMetadata();
        if (m == null) return null;
        String t = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        if (t == null) t = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        return t == null || t.trim().isEmpty() ? null : t.trim();
    }
}
