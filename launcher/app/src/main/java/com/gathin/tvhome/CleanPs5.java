package com.gathin.tvhome;

import android.content.Context;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * «PlayStation 5 включилась»: ловим, когда устройство PS5 по HDMI CEC становится подключённым (или появляется).
 * Какой сигнал даёт именно этот телевизор, заранее неизвестно: MediaTek держит CEC-вход HDMI100004 в состоянии
 * «подключён», даже пока приставка спит. Поэтому все события входов пишутся в logcat с тегом CleanPs5 —
 * по ним видно, на что опираться.
 */
final class CleanPs5 extends TvInputManager.TvInputCallback {
    static final String TAG = "CleanPs5";

    interface Listener {
        void ps5On(String inputId);

        /** Входы появились или пропали: плитку PS5 пора проверить. */
        default void inputsChanged() {}
    }

    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Integer> states = new HashMap<>();
    private TvInputManager tim;

    CleanPs5(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        tim = (TvInputManager) ctx.getSystemService(Context.TV_INPUT_SERVICE);
        if (tim == null) return;
        try {
            List<TvInputInfo> all = tim.getTvInputList();
            StringBuilder b = new StringBuilder("inputs:");
            for (TvInputInfo i : all) {
                int s = tim.getInputState(i.getId());
                states.put(i.getId(), s);
                if (i.getType() == TvInputInfo.TYPE_HDMI) b.append(' ').append(shortId(i.getId())).append('=').append(s)
                        .append(isPs5(i) ? "(ps5)" : "");
            }
            Log.i(TAG, b.toString());
            tim.registerCallback(this, main);
        } catch (RuntimeException e) {
            Log.w(TAG, "start: " + e);
        }
    }

    void stop() {
        if (tim != null) tim.unregisterCallback(this);
    }

    @Override
    public void onInputStateChanged(String inputId, int state) {
        Integer was = states.put(inputId, state);
        TvInputInfo info = info(inputId);
        boolean ps = isPs5(info);
        Log.i(TAG, "state " + shortId(inputId) + " " + was + "→" + state + (ps ? " (ps5)" : ""));
        if (ps && state == TvInputManager.INPUT_STATE_CONNECTED && (was == null || was != state)) listener.ps5On(inputId);
        listener.inputsChanged();
    }

    @Override
    public void onInputAdded(String inputId) {
        TvInputInfo info = info(inputId);
        int s = tim == null ? -1 : tim.getInputState(inputId);
        states.put(inputId, s);
        boolean ps = isPs5(info);
        Log.i(TAG, "added " + shortId(inputId) + " state=" + s + (ps ? " (ps5)" : ""));
        if (ps && s == TvInputManager.INPUT_STATE_CONNECTED) listener.ps5On(inputId);
        listener.inputsChanged();
    }

    @Override
    public void onInputRemoved(String inputId) {
        states.remove(inputId);
        Log.i(TAG, "removed " + shortId(inputId));
        listener.inputsChanged();
    }

    @Override
    public void onInputUpdated(String inputId) {
        Log.i(TAG, "updated " + shortId(inputId));
    }

    @Override
    public void onTvInputInfoUpdated(TvInputInfo info) {
        Log.i(TAG, "info " + shortId(info.getId()) + (isPs5(info) ? " (ps5)" : ""));
    }

    /** Вход PS5 (CEC-устройство на порту HDMI) или null, если телевизор её не видит. */
    String find() {
        if (tim == null) return null;
        try {
            for (TvInputInfo i : tim.getTvInputList()) if (isPs5(i)) return i.getId();
        } catch (RuntimeException e) {
            Log.w(TAG, "find: " + e);
        }
        return null;
    }

    /** Порт устройства в «режиме ожидания»: так MediaTek показывает спящую PS5. */
    boolean asleep(String inputId) {
        TvInputInfo i = info(inputId);
        if (i == null || i.getParentId() == null || tim == null) return false;
        try {
            return tim.getInputState(i.getParentId()) == TvInputManager.INPUT_STATE_CONNECTED_STANDBY;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private TvInputInfo info(String id) {
        try {
            return tim == null ? null : tim.getTvInputInfo(id);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private boolean isPs5(TvInputInfo i) {
        if (i == null || i.getParentId() == null) return false;
        CharSequence l = i.loadCustomLabel(ctx);
        if (l == null || l.length() == 0) l = i.loadLabel(ctx);
        String s = l == null ? "" : l.toString().toLowerCase(Locale.ROOT);
        return s.contains("ps5") || s.contains("playstation");
    }

    private static String shortId(String id) {
        int slash = id.lastIndexOf('/');
        return slash >= 0 ? id.substring(slash + 1) : id;
    }
}
