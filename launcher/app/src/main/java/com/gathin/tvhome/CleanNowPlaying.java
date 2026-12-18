package com.gathin.tvhome;

import android.content.ComponentName;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Слушатель уведомлений. Уведомления не читает: доступ к нему нужен, чтобы MediaSessionManager отдал лаунчеру
 * медиасеансы — для капсулы «Сейчас играет» (CleanMedia) и для «Досмотреть» (CleanResume). Система держит
 * этот сервис подключённым, даже когда лаунчер за другим приложением, поэтому позицию в видео он запоминает
 * сам, пока смотрят. Включается по adb:
 *
 *   adb shell cmd notification allow_listener com.gathin.tvhome/.CleanNowPlaying
 */
public class CleanNowPlaying extends NotificationListenerService
        implements MediaSessionManager.OnActiveSessionsChangedListener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<MediaController> controllers = new ArrayList<>();
    private MediaSessionManager msm;

    private final class Watch extends MediaController.Callback {
        final MediaController c;

        Watch(MediaController c) {
            this.c = c;
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            CleanResume.record(CleanNowPlaying.this, c);
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            CleanResume.record(CleanNowPlaying.this, c);
        }
    }

    private final List<Watch> watches = new ArrayList<>();

    @Override
    public void onListenerConnected() {
        msm = getSystemService(MediaSessionManager.class);
        if (msm == null) return;
        try {
            ComponentName me = new ComponentName(this, CleanNowPlaying.class);
            msm.addOnActiveSessionsChangedListener(this, me, main);
            onActiveSessionsChanged(msm.getActiveSessions(me));
        } catch (SecurityException e) {
            Log.w(CleanResume.TAG, "sessions: " + e);
        }
    }

    @Override
    public void onListenerDisconnected() {
        if (msm != null) msm.removeOnActiveSessionsChangedListener(this);
        unwatch();
    }

    @Override
    public void onActiveSessionsChanged(List<MediaController> list) {
        // Перед тем как отпустить старые сеансы, запомним, где они остановились.
        for (MediaController c : controllers) CleanResume.record(this, c);
        unwatch();
        if (list == null) return;
        for (MediaController c : list) {
            Watch w = new Watch(c);
            c.registerCallback(w, main);
            controllers.add(c);
            watches.add(w);
            CleanResume.record(this, c);
        }
    }

    private void unwatch() {
        for (int i = 0; i < controllers.size(); i++) controllers.get(i).unregisterCallback(watches.get(i));
        controllers.clear();
        watches.clear();
    }
}
