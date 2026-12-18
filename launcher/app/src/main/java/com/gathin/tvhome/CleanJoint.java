package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * JointSpace API 6 самого телевизора Philips (служба org.droidtv.xtv, https://127.0.0.1:1926/6/, digest).
 * Ключ спаривания кладётся по adb в CleanSecrets; без него панель открывает родные меню Philips.
 *
 * Номера пунктов меню (node_id) у каждой прошивки свои, поэтому они не зашиты: лаунчер один раз читает
 * menuitems/settings/structure и находит пункты по их постоянному имени (context). Список запоминается до
 * смены прошивки (Build.FINGERPRINT). Пункт или значение, которых на этой прошивке нет, не записываются.
 */
final class CleanJoint {
    static final String MOTION = "motion_style";                 // 0 Выкл, 1 Pure Cinema, 2 Фильм, 3 Стандарт, 4 Плавно, 5 Личный
    static final String SLEEP = "sleeptimer";                    // таймер сна, минуты 0–180 шагом 5
    static final String FOLLOW_VIDEO = "ambilight_follow_video"; // 1 Стандарт, 2 Естественный, 3 Спорт, 4 Яркий, 5 Игра
    static final String FOLLOW_AUDIO = "ambilight_follow_audio"; // 101, 103, 107
    static final String LOUNGE = "ambilight_lounge_light";       // 201 Лава, 202 Вода, 203 Природа, 207 Тёплый белый, 208 свой
    static final String BRIGHT = "ambilight_brightness";         // 0–10
    static final String SAT = "ambilight_saturation";            // −2…2
    static final String[] USED = {MOTION, SLEEP, FOLLOW_VIDEO, FOLLOW_AUDIO, LOUNGE, BRIGHT, SAT};

    /** Пункт меню этой прошивки: номер, допустимые значения списка или границы ползунка. */
    static final class Node {
        final int id;
        final int[] items;          // LIST_NODE: enum_id; null у ползунка
        final int min, max, step;   // SLIDER_NODE

        Node(int id, int[] items, int min, int max, int step) {
            this.id = id;
            this.items = items;
            this.min = min;
            this.max = max;
            this.step = step;
        }

        boolean accepts(String field, int value) {
            if ("selected_item".equals(field)) {
                if (items == null) return false;
                for (int i : items) if (i == value) return true;
                return false;
            }
            return items == null && value >= min && value <= max && (step <= 1 || (value - min) % step == 0);
        }
    }

    /** Что прочитали с телевизора. Поле -1 / null — не прочиталось. */
    static final class State {
        boolean on;
        String style = "";            // FOLLOW_VIDEO, FOLLOW_AUDIO, FOLLOW_COLOR, LOUNGE, OFF…
        String menuSetting = "";
        int video = -1, audio = -1, lounge = -1, bright = -1, sat = Integer.MIN_VALUE;
        int motion = -1, sleep = -1;
        boolean motionAvailable = true;
    }

    interface Done<T> {
        void done(T result);   // null — нет связи или нет ключа
    }

    private static final String PREFS = "clean_home", KEY_USER = "js_user", KEY_KEY = "js_key", KEY_HOST = "js_host",
            KEY_MENU = "js_menu", KEY_MENU_BUILD = "js_menu_build";

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private String nonce, realm, opaque, host;
    private int nc;
    /** context → пункт меню; null — ещё не прочитано. Только из io. */
    private Map<String, Node> menu;

    CleanJoint(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    boolean paired() {
        SharedPreferences p = prefs(ctx);
        return !p.getString(KEY_USER, "").isEmpty() && !p.getString(KEY_KEY, "").isEmpty();
    }

    static void saveKey(Context ctx, String user, String key) {
        prefs(ctx).edit().putString(KEY_USER, user).putString(KEY_KEY, key).apply();
    }

    /** Адрес телевизора, если лаунчер работает не на нём самом (проверка в эмуляторе); пусто — 127.0.0.1. */
    static void saveHost(Context ctx, String host) {
        prefs(ctx).edit().putString(KEY_HOST, host).apply();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    void shutdown() {
        io.shutdownNow();
    }

    // ---- чтение ----

    void read(Done<State> done) {
        run(() -> {
            State s = new State();
            JSONObject power = call("GET", "ambilight/power", null);
            if (power == null) return null;
            s.on = "On".equalsIgnoreCase(power.optString("power"));
            JSONObject cfg = call("GET", "ambilight/currentconfiguration", null);
            if (cfg != null) {
                s.style = cfg.optString("styleName");
                s.menuSetting = cfg.optString("menuSetting");
            }
            Map<String, Node> m = menu();
            List<Integer> ids = new ArrayList<>();
            for (String c : USED) if (m.containsKey(c)) ids.add(m.get(c).id);
            JSONObject cur = ids.isEmpty() ? null : call("POST", "menuitems/settings/current", nodes(ids));
            JSONArray values = cur == null ? null : cur.optJSONArray("values");
            for (int i = 0; values != null && i < values.length(); i++) {
                JSONObject v = values.optJSONObject(i).optJSONObject("value");
                if (v == null) continue;
                JSONObject data = v.optJSONObject("data");
                int id = v.optInt("Nodeid");
                int item = data == null ? -1 : data.optInt("selected_item", -1);
                int value = data == null ? Integer.MIN_VALUE : data.optInt("value", Integer.MIN_VALUE);
                if (id == idOf(m, MOTION)) {
                    s.motion = item;
                    s.motionAvailable = v.optBoolean("Available", true) && v.optBoolean("Controllable", true);
                } else if (id == idOf(m, SLEEP)) s.sleep = value == Integer.MIN_VALUE ? -1 : value;
                else if (id == idOf(m, FOLLOW_VIDEO)) s.video = item;
                else if (id == idOf(m, FOLLOW_AUDIO)) s.audio = item;
                else if (id == idOf(m, LOUNGE)) s.lounge = item;
                else if (id == idOf(m, BRIGHT)) s.bright = value == Integer.MIN_VALUE ? -1 : value;
                else if (id == idOf(m, SAT)) s.sat = value;
            }
            return s;
        }, done);
    }

    // ---- запись (меняет телевизор: вызывается только по нажатию в панели) ----

    void power(boolean on, Done<Boolean> done) {
        post("ambilight/power", json("power", on ? "On" : "Off"), done);
    }

    /** Ambilight по видео: STANDARD, NATURAL, SPORTS, VIVID, GAME. */
    void followVideo(String menuSetting, Done<Boolean> done) {
        try {
            JSONObject o = new JSONObject().put("styleName", "FOLLOW_VIDEO").put("isExpert", false)
                    .put("menuSetting", menuSetting);
            post("ambilight/currentconfiguration", o, done);
        } catch (Exception e) {
            done.done(false);
        }
    }

    void selectItem(String context, int item, Done<Boolean> done) {
        update(context, "selected_item", item, done);
    }

    void slider(String context, int value, Done<Boolean> done) {
        update(context, "value", value, done);
    }

    /** Пишет только в пункт, найденный по имени на этой прошивке, и только допустимое для него значение. */
    private void update(String context, String field, int value, Done<Boolean> done) {
        run(() -> {
            Node node = menu().get(context);
            if (node == null || !node.accepts(field, value)) return null;
            JSONObject v = new JSONObject().put("Nodeid", node.id).put("Controllable", true).put("Available", true)
                    .put("data", new JSONObject().put(field, value));
            JSONObject body = new JSONObject().put("values",
                    new JSONArray().put(new JSONObject().put("value", v)));
            return call("POST", "menuitems/settings/update", body.toString()) != null ? Boolean.TRUE : null;
        }, r -> done.done(r != null && r));
    }

    // ---- пункты меню этой прошивки ----

    private static int idOf(Map<String, Node> m, String context) {
        Node n = m.get(context);
        return n == null ? Integer.MIN_VALUE : n.id;
    }

    /** Пункты, которые нужны панели, по именам. Только из io: при первом вызове может сходить к телевизору. */
    private Map<String, Node> menu() throws Exception {
        if (menu != null) return menu;
        SharedPreferences p = prefs(ctx);
        String build = String.valueOf(Build.FINGERPRINT);
        String cached = p.getString(KEY_MENU, "");
        if (!cached.isEmpty() && build.equals(p.getString(KEY_MENU_BUILD, ""))) {
            menu = decode(new JSONObject(cached));
            return menu;
        }
        JSONObject structure = call("GET", "menuitems/settings/structure", null);
        if (structure == null) return Collections.emptyMap();   // нет связи: попробуем в следующий раз
        menu = findNodes(structure, USED);
        p.edit().putString(KEY_MENU, encode(menu).toString()).putString(KEY_MENU_BUILD, build).apply();
        return menu;
    }

    /** Ищет в дереве menuitems/settings/structure пункты с этими context. */
    static Map<String, Node> findNodes(JSONObject structure, String... contexts) {
        Map<String, Node> out = new HashMap<>();
        List<String> wanted = java.util.Arrays.asList(contexts);
        walk(structure, wanted, out);
        return out;
    }

    private static void walk(Object o, List<String> wanted, Map<String, Node> out) {
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) walk(a.opt(i), wanted, out);
            return;
        }
        if (!(o instanceof JSONObject)) return;
        JSONObject n = (JSONObject) o;
        String context = n.optString("context", "");
        if (wanted.contains(context) && !out.containsKey(context) && n.has("node_id")) {
            Node node = node(n);
            if (node != null) out.put(context, node);
        }
        JSONArray names = n.names();
        for (int i = 0; names != null && i < names.length(); i++) walk(n.opt(names.optString(i)), wanted, out);
    }

    private static Node node(JSONObject n) {
        int id = n.optInt("node_id");
        JSONObject data = n.optJSONObject("data");
        String type = n.optString("type");
        if (data == null) return null;
        if ("LIST_NODE".equals(type)) {
            JSONArray enums = data.optJSONArray("enums");
            if (enums == null) return null;
            int[] items = new int[enums.length()];
            for (int i = 0; i < items.length; i++) items[i] = enums.optJSONObject(i).optInt("enum_id");
            return new Node(id, items, 0, 0, 0);
        }
        if ("SLIDER_NODE".equals(type)) {
            JSONObject sl = data.optJSONObject("slider_data");
            if (sl == null) return null;
            return new Node(id, null, sl.optInt("min"), sl.optInt("max"), sl.optInt("step_size", 1));
        }
        return null;
    }

    static JSONObject encode(Map<String, Node> m) throws Exception {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, Node> e : m.entrySet()) {
            Node n = e.getValue();
            JSONObject j = new JSONObject().put("id", n.id).put("min", n.min).put("max", n.max).put("step", n.step);
            if (n.items != null) {
                JSONArray a = new JSONArray();
                for (int i : n.items) a.put(i);
                j.put("items", a);
            }
            o.put(e.getKey(), j);
        }
        return o;
    }

    static Map<String, Node> decode(JSONObject o) {
        Map<String, Node> m = new HashMap<>();
        JSONArray names = o.names();
        for (int i = 0; names != null && i < names.length(); i++) {
            String k = names.optString(i);
            JSONObject j = o.optJSONObject(k);
            if (j == null) continue;
            JSONArray a = j.optJSONArray("items");
            int[] items = null;
            if (a != null) {
                items = new int[a.length()];
                for (int x = 0; x < items.length; x++) items[x] = a.optInt(x);
            }
            m.put(k, new Node(j.optInt("id"), items, j.optInt("min"), j.optInt("max"), j.optInt("step")));
        }
        return m;
    }

    private void post(String path, JSONObject body, Done<Boolean> done) {
        run(() -> call("POST", path, body.toString()) != null ? Boolean.TRUE : null,
                r -> done.done(r != null && r));
    }

    // ---- сеть ----

    private interface Job<T> {
        T run() throws Exception;
    }

    private <T> void run(Job<T> job, Done<T> done) {
        if (!paired()) {
            done.done(null);
            return;
        }
        try {
            io.execute(() -> {
                T r = null;
                try {
                    r = job.run();
                } catch (Exception ignored) {
                    // нет связи: панель покажет родное меню
                }
                final T result = r;
                main.post(() -> done.done(result));
            });
        } catch (RuntimeException rejected) {
            done.done(null);
        }
    }

    private static String nodes(List<Integer> ids) {
        StringBuilder b = new StringBuilder("{\"nodes\":[");
        for (int i = 0; i < ids.size(); i++) b.append(i == 0 ? "" : ",").append("{\"nodeid\":").append(ids.get(i)).append('}');
        return b.append("]}").toString();
    }

    private static JSONObject json(String k, String v) {
        try {
            return new JSONObject().put(k, v);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Ответ сервера как JSON ({} для пустого тела), или null при ошибке. Вызывается только из io. */
    private JSONObject call(String method, String path, String body) throws Exception {
        List<String> hosts = new ArrayList<>();
        String fixed = prefs(ctx).getString(KEY_HOST, "");
        if (!fixed.isEmpty()) hosts.add(fixed);
        if (host != null && !hosts.contains(host)) hosts.add(host);
        if (!hosts.contains("127.0.0.1")) hosts.add("127.0.0.1");
        for (String ip : ownAddresses()) if (!hosts.contains(ip)) hosts.add(ip);
        for (String h : hosts) {
            try {
                JSONObject r = callOn(h, method, path, body);
                host = h;
                return r;
            } catch (java.io.IOException unreachable) {
                // следующий адрес
            }
        }
        return null;
    }

    private JSONObject callOn(String h, String method, String path, String body) throws Exception {
        String uri = "/6/" + path;
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpsURLConnection c = (HttpsURLConnection) new URL("https://" + h + ":1926" + uri).openConnection();
            c.setSSLSocketFactory(TRUST_SELF);
            c.setHostnameVerifier((name, session) -> true);   // свой же телевизор с самоподписанным сертификатом
            c.setConnectTimeout(3000);
            c.setReadTimeout(5000);
            c.setRequestMethod(method);
            if (nonce != null) c.setRequestProperty("Authorization", authorization(method, uri));
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            if (code == 401) {
                String challenge = c.getHeaderField("WWW-Authenticate");
                c.disconnect();
                if (challenge == null || !parseChallenge(challenge)) return null;
                continue;
            }
            if (code < 200 || code >= 300) {
                c.disconnect();
                return null;
            }
            String text;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                text = out.toString("UTF-8").trim();
            } finally {
                c.disconnect();
            }
            return text.isEmpty() || !text.startsWith("{") ? new JSONObject() : new JSONObject(text);
        }
        return null;
    }

    private boolean parseChallenge(String header) {
        realm = param(header, "realm");
        nonce = param(header, "nonce");
        opaque = param(header, "opaque");
        nc = 0;
        return realm != null && nonce != null;
    }

    private static String param(String header, String name) {
        Matcher m = Pattern.compile(name + "=\"([^\"]*)\"").matcher(header);
        return m.find() ? m.group(1) : null;
    }

    private String authorization(String method, String uri) throws Exception {
        SharedPreferences p = prefs(ctx);
        String user = p.getString(KEY_USER, ""), key = p.getString(KEY_KEY, "");
        String ha1 = md5(user + ":" + realm + ":" + key), ha2 = md5(method + ":" + uri);
        String count = String.format(Locale.ROOT, "%08x", ++nc);
        String cnonce = Long.toHexString(new SecureRandom().nextLong());
        String response = md5(ha1 + ":" + nonce + ":" + count + ":" + cnonce + ":auth:" + ha2);
        return "Digest username=\"" + user + "\", realm=\"" + realm + "\", nonce=\"" + nonce + "\", uri=\"" + uri
                + "\", qop=auth, nc=" + count + ", cnonce=\"" + cnonce + "\", response=\"" + response + "\""
                + (opaque != null ? ", opaque=\"" + opaque + "\"" : "");
    }

    private static String md5(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder b = new StringBuilder();
        for (byte x : d) b.append(String.format(Locale.ROOT, "%02x", x));
        return b.toString();
    }

    private static List<String> ownAddresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address) out.add(a.getHostAddress());
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** Сертификат JointSpace самоподписанный; этот сокет-фабрикой пользуется только запрос к самому телевизору. */
    private static final SSLSocketFactory TRUST_SELF = trustSelf();

    private static SSLSocketFactory trustSelf() {
        try {
            TrustManager[] tm = {new X509TrustManager() {
                @Override public void checkClientTrusted(X509Certificate[] chain, String type) { }
                @Override public void checkServerTrusted(X509Certificate[] chain, String type) { }
                @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }};
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, tm, new SecureRandom());
            return sc.getSocketFactory();
        } catch (Exception e) {
            return (SSLSocketFactory) SSLSocketFactory.getDefault();
        }
    }
}
