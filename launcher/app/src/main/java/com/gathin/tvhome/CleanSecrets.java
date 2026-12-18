package com.gathin.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Ключ JointSpace и гостевой Wi‑Fi для чистого экрана — только по adb, чтобы их не было в исходниках:
 *
 *   adb shell am broadcast -n com.gathin.tvhome/.CleanSecrets --es js_user U --es js_key K
 *   adb shell am broadcast -n com.gathin.tvhome/.CleanSecrets --es guest_ssid S --es guest_pass P
 *
 * В манифесте получатель закрыт разрешением DUMP: его есть у adb shell, но не у обычных приложений.
 */
public final class CleanSecrets extends BroadcastReceiver {
    static final String PREFS = "clean_home", GUEST_SSID = "guest_ssid", GUEST_PASS = "guest_pass";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        String user = intent.getStringExtra("js_user"), key = intent.getStringExtra("js_key");
        if (user != null && key != null) CleanJoint.saveKey(ctx, user, key);
        String host = intent.getStringExtra("js_host");
        if (host != null) CleanJoint.saveHost(ctx, host);
        String ssid = intent.getStringExtra(GUEST_SSID), pass = intent.getStringExtra(GUEST_PASS);
        if (ssid != null) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(GUEST_SSID, ssid).putString(GUEST_PASS, pass == null ? "" : pass).apply();
        }
        setResultCode(1);
        setResultData("ok");
    }

    static String guestSsid(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(GUEST_SSID, "");
    }

    static String guestPass(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(GUEST_PASS, "");
    }
}
