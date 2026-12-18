package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Погода для шапки чистого экрана: Open-Meteo (без ключа), сейчас + «вечером/ночью» + «завтра».
 * Последний ответ лежит в настройках, поэтому после перезапуска строка видна сразу, а не через запрос.
 */
final class CleanWeather {
    /** Готовая погода: иконка, температура сейчас, описание, прогноз (может быть пустым). */
    static final class Now {
        final int icon;
        final String temp, text, forecast;

        Now(int icon, String temp, String text, String forecast) {
            this.icon = icon;
            this.temp = temp;
            this.text = text;
            this.forecast = forecast;
        }
    }

    interface Listener {
        void onWeather(Now now);
    }

    static final long REFRESH_MS = 30 * 60_000L;
    private static final String PREFS = "clean_home", KEY_JSON = "weather_json", KEY_AT = "weather_at";

    private final Context ctx;
    private final String lat, lon;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private boolean loading;

    CleanWeather(Context ctx, String lat, String lon, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.lat = lat;
        this.lon = lon;
        this.listener = listener;
    }

    boolean configured() {
        return lat != null && !lat.isEmpty() && lon != null && !lon.isEmpty();
    }

    /** Показывает сохранённую погоду и, если она старше получаса, запрашивает свежую. */
    void refresh() {
        if (!configured()) return;
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String cached = prefs.getString(KEY_JSON, null);
        if (cached != null) deliver(parse(cached));
        if (loading || System.currentTimeMillis() - prefs.getLong(KEY_AT, 0) < REFRESH_MS) return;
        loading = true;
        io.execute(() -> {
            String json = null;
            try {
                json = get("https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                        + "&current=temperature_2m,weather_code&hourly=temperature_2m"
                        + "&daily=temperature_2m_max,weather_code&timezone=auto&forecast_days=2");
            } catch (Exception ignored) {
                // нет сети или сервис не ответил: остаётся прошлая погода
            }
            final String got = json;
            main.post(() -> {
                loading = false;
                if (got == null) return;
                Now now = parse(got);
                if (now == null) return;
                prefs.edit().putString(KEY_JSON, got).putLong(KEY_AT, System.currentTimeMillis()).apply();
                deliver(now);
            });
        });
    }

    void shutdown() {
        io.shutdownNow();
    }

    private void deliver(Now now) {
        if (now != null) listener.onWeather(now);
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    Now parse(String json) {
        try {
            JSONObject o = new JSONObject(json);
            JSONObject cur = o.getJSONObject("current");
            double t = cur.getDouble("temperature_2m");
            int code = cur.getInt("weather_code");
            String time = cur.getString("time");                 // местное время точки: 2026-12-08T17:30
            String day = time.substring(0, 10);
            int hour = Integer.parseInt(time.substring(11, 13));
            StringBuilder fc = new StringBuilder();
            JSONObject hourly = o.optJSONObject("hourly");
            if (hourly != null) {
                // до 18:00 — «вечером» (21:00), позже — «ночью» (03:00 следующего дня)
                JSONArray times = hourly.getJSONArray("time"), temps = hourly.getJSONArray("temperature_2m");
                String want = hour < 18 ? day + "T21:00" : null;
                if (want == null) {
                    JSONObject daily = o.optJSONObject("daily");
                    if (daily != null && daily.getJSONArray("time").length() > 1) {
                        want = daily.getJSONArray("time").getString(1) + "T03:00";
                    }
                }
                for (int i = 0; want != null && i < times.length(); i++) {
                    if (want.equals(times.getString(i))) {
                        fc.append(ctx.getString(hour < 18 ? R.string.clean_fc_evening : R.string.clean_fc_night, deg(temps.getDouble(i))));
                        break;
                    }
                }
            }
            JSONObject daily = o.optJSONObject("daily");
            if (daily != null && daily.getJSONArray("temperature_2m_max").length() > 1) {
                if (fc.length() > 0) fc.append(" · ");
                fc.append(ctx.getString(R.string.clean_fc_tomorrow, deg(daily.getJSONArray("temperature_2m_max").getDouble(1))));
                String p = precip(daily.getJSONArray("weather_code").getInt(1));
                if (p != null) fc.append(", ").append(p);
            }
            return new Now(icon(code), deg(t), text(code), fc.toString());
        } catch (Exception e) {
            return null;
        }
    }

    /** −4°, 0°, +2°: настоящий минус, плюс у положительных — как в прототипе. */
    static String deg(double v) {
        long r = Math.round(v);
        if (r == 0) return "0°";
        return (r > 0 ? "+" : "−") + Math.abs(r) + "°";
    }

    /** Код погоды WMO (Open-Meteo) → подпись. */
    String text(int c) {
        int id = textId(c);
        return id != 0 ? ctx.getString(id) : String.format(Locale.ROOT, "%d", c);
    }

    static int textId(int c) {
        if (c == 0) return R.string.clean_w_clear;
        if (c == 1) return R.string.clean_w_mainly_clear;
        if (c == 2) return R.string.clean_w_partly_cloudy;
        if (c == 3) return R.string.clean_w_overcast;
        if (c == 45 || c == 48) return R.string.clean_w_fog;
        if (c >= 51 && c <= 57) return R.string.clean_w_drizzle;
        if (c >= 61 && c <= 67) return R.string.clean_w_rain;
        if (c >= 71 && c <= 77) return R.string.clean_w_snow;
        if (c >= 80 && c <= 82) return R.string.clean_w_showers;
        if (c == 85 || c == 86) return R.string.clean_w_snow_showers;
        if (c >= 95) return R.string.clean_w_storm;
        return 0;
    }

    private String precip(int c) {
        if ((c >= 51 && c <= 67) || (c >= 80 && c <= 82)) return ctx.getString(R.string.clean_p_rain);
        if ((c >= 71 && c <= 77) || c == 85 || c == 86) return ctx.getString(R.string.clean_p_snow);
        if (c >= 95) return ctx.getString(R.string.clean_p_storm);
        return null;
    }

    static int icon(int c) {
        if (c <= 1) return R.drawable.clean_ic_w_sun;
        if (c == 2) return R.drawable.clean_ic_w_partly;
        if (c == 45 || c == 48) return R.drawable.clean_ic_w_fog;
        if ((c >= 71 && c <= 77) || c == 85 || c == 86) return R.drawable.clean_ic_w_snow;
        if (c >= 95) return R.drawable.clean_ic_w_storm;
        if (c >= 51) return R.drawable.clean_ic_w_rain;
        return R.drawable.clean_ic_w_cloud;
    }
}
