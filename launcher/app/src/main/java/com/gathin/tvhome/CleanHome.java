package com.gathin.tvhome;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable.Orientation;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Чистый главный экран (тема «Чистая» из prototype/index.html): часы с датой и погодой, капсула «Источник ·
 * Ambilight» и слева от неё «Сейчас играет», название приложения в фокусе, док, ниже полосы «Продолжить»
 * и новинок (CleanRows) и сетка «Все приложения». Когда включается PS5 — предложение переключиться.
 *
 * Лежит поверх старого экрана MainActivity: всё старое (порядок, док владельца, перезагрузка плиток, Home,
 * службы клавиш) работает как раньше, этот вид только рисует плитки из AppAdapter и ведёт фокус сам.
 * Размеры — в пикселях макета 1920×1080, умножаются на k = ширина экрана / 1920.
 */
@SuppressLint("ViewConstructor")
final class CleanHome extends FrameLayout {
    /** Ключ в настройках лаунчера (Config.SETTINGS_NAME): чистый экран или старый. */
    static final String PREF = "clean_home";

    static boolean enabled(Context ctx) {
        return ctx.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF, ctx.getResources().getBoolean(R.bool.clean_home));
    }

    interface Host {
        void openLauncherSettings();
        void openInput(String inputId);
        void openLiveTv();

        /** Удержание OK на плитке: поднять её (порядок плиток, как в старом экране). false — двигать нечего. */
        boolean beginMove(String key);

        /** Поднятую плитку — на эту позицию AppAdapter. */
        void moveTo(int position);

        /** Положить плитку и сохранить порядок. */
        void endMove();

        /** Перестановка ещё идёт (её могли закончить снаружи: установка приложения, уход с экрана). */
        boolean isMoving();
    }

    // ---- макет (px при ширине 1920) ----
    private static final int SAFE_X = 112, SAFE_Y = 64;
    private static final int TILE_W = 256, TILE_H = 144, GAP = 32, R_TILE = 16, COLS = 6;
    /** Мест под приложения в доке (MainActivity.COLUMNS): шестое занимает плитка PS5. */
    static final int DOCK_APPS = COLS - 1;
    private static final int SHELF_TOP = 616, DOCK_TOP = 704, PITCH = 208;
    /** Полосы под доком: первая — через 64 от низа дока, между полосами тоже 64 (--sec-gap). */
    private static final int SEC_TOP = DOCK_TOP + 144 + 64, SEC_GAP = 64, SEC_HEAD = 40;
    private static final int T1 = 0xF5FFFFFF, T2 = 0x9EFFFFFF, T3 = 0x66FFFFFF;
    private static final float CAP = 0.7273f;           // высота прописной у Inter, доля кегля
    private static final float PEEK = 0.16f;            // полосы и «Все приложения», пока фокус на доке

    // ---- движение: те же кривая и длительности, что в прототипе ----
    private static final Interpolator EASE = new PathInterpolator(0.2f, 0.8f, 0.2f, 1f);
    private static final int D_OUT = 120, D_FOCUS = 160, D_PANEL = 240, D_SCROLL = 420;

    private static final int[] WALLS = {R.drawable.clean_wall_graphite, R.drawable.clean_wall_ember};
    private static final String STATE = "clean_home", KEY_WALL = "wall";

    private static final int DOCK = 0, GRID = 1, CAPS = 2, CONT = 3, NEW = 4, NP = 5;
    private static final int PS_SHOW_MS = 10_000;
    /** Сколько держать OK на плитке, чтобы её поднять (как HOLD_OK_MS в MainActivity). */
    private static final long HOLD_MS = 550;
    /** Позиция плитки PS5 в dockPos: её нет в AppAdapter, она всегда первая в доке, как в прототипе. */
    private static final int PS_POS = -2;
    private static final String PS_KEY = "input:ps5";

    private final Activity act;
    private final AppAdapter adapter;
    private final Host host;
    private final float k;
    private final Handler main = new Handler(Looper.getMainLooper());

    private final ImageView wall;
    private final FrameLayout scroller, apps, gridBox, header, shelf;
    private final TextView date, wxText, title, sub, appsTitle;
    private final ImageView wxIcon;
    private final LinearLayout capRow, capsule;
    private final List<CapItem> caps = new ArrayList<>();
    private final View capDiv;
    private final CleanWeather weather;
    private final CleanJoint joint;
    private final CleanPanel panel;
    private final View scrim, blackout;
    private final TextView toastView, blackoutText;
    private boolean panelOpen, dark;

    // ---- этап 3: полосы, «Сейчас играет», PS5 ----
    private final CleanUi ui;
    private final CleanArt art;
    private final CleanRows rows;
    private final CleanMedia media;
    private final CleanPs5 ps5;
    private CleanTrack contTrack, newTrack;
    private int contTop = -1, newTop = -1, appsTop = SEC_TOP, ci, ni;
    /** Высота всей прокручиваемой ленты в пикселях макета (не меньше экрана). */
    private int contentH = 1080;
    private final LinearLayout npCap;
    private final ImageView npIcon, npPlay;
    private final TextView npText;
    private CleanMedia.Now npNow;
    private final LinearLayout psb;
    private String psInput;
    private final Runnable psHide = () -> showPs(null);

    private final List<Integer> dockPos = new ArrayList<>(), gridPos = new ArrayList<>();
    private final List<Tile> dockTiles = new ArrayList<>(), gridTiles = new ArrayList<>();
    private final List<TextView> gridCaps = new ArrayList<>();
    private String signature = "";

    private int zone = DOCK, di, gi;
    private int shownPosition = -1, shownIdx = -1;
    /** Удержание OK на плитке дока или сетки: OK срабатывает на отпускание, удержание поднимает плитку. */
    private boolean holdArmed, holdFired;
    private long holdDown;
    private final Runnable holdTimer = this::fireHold;
    /** Плитка, которую переносят, или null. */
    private String movingKey;

    /** Вход PS5, когда её плитка есть в доке. */
    private String psTile;
    private boolean below;
    private boolean resumed;
    private int wallIndex;

    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            updateDate();
            long now = System.currentTimeMillis();
            main.postDelayed(this, 60_000 - now % 60_000 + 50);
        }
    };
    private final Runnable weatherTick = new Runnable() {
        @Override
        public void run() {
            weather.refresh();
            main.postDelayed(this, CleanWeather.REFRESH_MS);
        }
    };
    private final Runnable rebuildSoon = this::rebuild;

    CleanHome(Activity act, AppAdapter adapter, Host host) {
        super(act);
        this.act = act;
        this.adapter = adapter;
        this.host = host;
        this.k = act.getResources().getDisplayMetrics().widthPixels / 1920f;
        setBackgroundColor(0xFF000000);
        setFocusable(true);
        // Иначе в режиме касания (эмулятор, пульт с тачпадом) фокус не держится и первую клавишу съедает система.
        setFocusableInTouchMode(true);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        setClipChildren(true);

        // Обои: затемнение сверху и снизу уже запечено в картинку вместе с зерном (prototype/tools/make_wallpapers.py).
        wall = new ImageView(act);
        wall.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(wall, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        wallIndex = Math.floorMod(state().getInt(KEY_WALL, 0), WALLS.length);
        showWall();

        // Док и «Все приложения» едут вместе, когда фокус уходит в сетку.
        scroller = new FrameLayout(act);
        scroller.setClipChildren(false);
        addView(scroller, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        apps = new FrameLayout(act);
        apps.setClipChildren(false);
        apps.setAlpha(PEEK);
        scroller.addView(apps, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        // «Все приложения»: свой отсчёт от верха секции, секция сдвигается, когда над ней появляются полосы.
        gridBox = new FrameLayout(act);
        gridBox.setClipChildren(false);
        LayoutParams glp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        glp.topMargin = px(SEC_TOP);
        apps.addView(gridBox, glp);
        appsTitle = text(600, 20, T2, -0.01f);
        appsTitle.setText(R.string.clean_all_apps);
        place(gridBox, appsTitle, SAFE_X, top(appsTitle, base(0, 24, 20)));
        ui = new CleanUi(act);
        art = new CleanArt(act);

        // ---- шапка ----
        header = new FrameLayout(act);
        // Капсулы в фокусе крупнее (1.04) и выходят за свой ряд: шапка их не режет.
        header.setClipChildren(false);
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        place(header, row, SAFE_X - 6, 0);
        TextClock clock = new TextClock(act);
        style(clock, 200, 110, T1, -0.035f);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("HH:mm");
        clock.setFontFeatureSettings("tnum");
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = top(clock, SAFE_Y + 80);       // базовая линия часов = низ строки 80: цифры 64…144
        row.addView(clock, clp);
        FrameLayout meta = new FrameLayout(act);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.leftMargin = px(32);
        row.addView(meta, mlp);
        // Две строки высотой в прописную: дата — верх прописных на 64, погода — базовая линия на 144.
        float capH = CAP * 24;
        date = text(400, 24, T1, -0.01f);
        place(meta, date, 0, top(date, base(SAFE_Y, capH, 24)));
        wxIcon = new ImageView(act);
        wxIcon.setColorFilter(T1);
        float wxTop = SAFE_Y + 80 - capH;
        place(meta, wxIcon, 0, Math.round((wxTop + capH / 2 - 14) * k), px(28), px(28));
        wxText = text(400, 24, T2, -0.01f);
        place(meta, wxText, 28 + 8, top(wxText, base(wxTop, capH, 24)));
        wxIcon.setVisibility(GONE);
        wxText.setVisibility(GONE);

        capsule = new LinearLayout(act);
        capsule.setOrientation(LinearLayout.HORIZONTAL);
        capsule.setGravity(Gravity.CENTER_VERTICAL);
        capsule.setPadding(px(8), 0, px(8), 0);
        // LinearLayout по умолчанию режет детей по внутреннему отступу: таблетка в фокусе теряла край.
        capsule.setClipToPadding(false);
        capsule.setClipChildren(false);
        capsule.setBackground(round(32, 0x14FFFFFF));
        // Ряд капсул справа: «Сейчас играет» (пока что-то играет) и через 16 — главная.
        capRow = new LinearLayout(act);
        capRow.setOrientation(LinearLayout.HORIZONTAL);
        capRow.setClipChildren(false);
        capRow.setClipToPadding(false);
        LayoutParams cap = new LayoutParams(LayoutParams.WRAP_CONTENT, px(64), Gravity.TOP | Gravity.END);
        cap.topMargin = px(SAFE_Y + 8);
        cap.rightMargin = px(SAFE_X);
        header.addView(capRow, cap);
        npCap = new LinearLayout(act);
        npCap.setOrientation(LinearLayout.HORIZONTAL);
        npCap.setGravity(Gravity.CENTER_VERTICAL);
        npCap.setPadding(px(8 + 12), 0, px(8 + 12), 0);
        npCap.setBackground(round(32, 0x14FFFFFF));
        npCap.setVisibility(GONE);
        npIcon = new ImageView(act);
        npCap.addView(npIcon, new LinearLayout.LayoutParams(px(20), px(20)));
        npText = text(400, 20, T2, -0.01f);
        npText.setMaxWidth(px(360));
        npText.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ntl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        ntl.leftMargin = px(12);
        npCap.addView(npText, ntl);
        npPlay = new ImageView(act);
        LinearLayout.LayoutParams npl = new LinearLayout.LayoutParams(px(20), px(20));
        npl.leftMargin = px(12);
        npCap.addView(npPlay, npl);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(64));
        nlp.rightMargin = px(16);
        capRow.addView(npCap, nlp);
        capRow.addView(capsule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(64)));
        // Одна кнопка: текущий вход и стиль Ambilight; OK открывает пункт управления (CleanPanel).
        caps.add(new CapItem(R.drawable.clean_ic_hdmi, act.getString(R.string.clean_source)));
        caps.add(new CapItem(R.drawable.clean_ic_bulb, "Ambilight"));
        capDiv = new View(act);
        capDiv.setBackgroundColor(0x1FFFFFFF);
        capsule.addView(caps.get(0), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(48)));
        capsule.addView(capDiv, new LinearLayout.LayoutParams(Math.max(1, px(1)), px(24)));
        capsule.addView(caps.get(1), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(48)));

        // ---- название приложения в фокусе ----
        shelf = new FrameLayout(act);
        addView(shelf, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        title = text(500, 36, T1, -0.015f);
        title.setMaxWidth(px(1200));
        title.setEllipsize(TextUtils.TruncateAt.END);
        place(shelf, title, SAFE_X, top(title, base(SHELF_TOP, 40, 36)));
        sub = text(400, 20, T2, -0.01f);
        place(shelf, sub, SAFE_X, top(sub, base(SHELF_TOP + 40 + 4, 24, 20)));

        // ---- пункт управления, подсказка, «только звук» ----
        scrim = new View(act);
        scrim.setBackgroundColor(0x73000000);
        scrim.setAlpha(0f);
        addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        joint = new CleanJoint(act);
        panel = new CleanPanel(act, joint, new CleanPanel.Owner() {
            @Override public void closePanel() { CleanHome.this.closePanel(); }
            @Override public void toast(String text) { CleanHome.this.toast(text); }
            @Override public void soundOnly() { CleanHome.this.soundOnly(); }
            @Override public void openInput(String id) { switchInput(id); }
            @Override public void openLiveTv() { media.pauseAll(); host.openLiveTv(); }
            @Override public void panelState(String input, String amb) { showCapsule(input, amb); }
        });
        LayoutParams plp = new LayoutParams(px(CleanPanel.W), px(400), Gravity.TOP | Gravity.END);
        plp.topMargin = px(SAFE_Y + 8);
        plp.rightMargin = px(SAFE_X);
        addView(panel, plp);
        toastView = text(400, 20, T1, -0.01f);
        toastView.setBackground(round(32, CleanUi.SURFACE));
        toastView.setPadding(px(32), px(16), px(32), px(16));
        toastView.setAlpha(0f);
        LayoutParams tlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        tlp.bottomMargin = px(48);
        addView(toastView, tlp);
        psb = buildPsBanner();
        blackout = new FrameLayout(act);
        blackout.setBackgroundColor(0xFF000000);
        blackout.setAlpha(0f);
        blackout.setVisibility(GONE);
        blackoutText = text(400, 18, 0x47FFFFFF, 0f);
        blackoutText.setSingleLine(false);
        blackoutText.setGravity(Gravity.CENTER_HORIZONTAL);
        blackoutText.setLineSpacing(px(28) - blackoutText.getPaint().getFontMetricsInt(null), 1f);
        blackoutText.setText(R.string.clean_blackout);
        LayoutParams blp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        blp.bottomMargin = px(64);
        ((FrameLayout) blackout).addView(blackoutText, blp);
        addView(blackout, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        String lat = act.getString(R.string.clean_weather_lat), lon = act.getString(R.string.clean_weather_lon);
        weather = new CleanWeather(act, lat, lon, this::showWeather);

        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onChanged() { rebuildLater(); }
            @Override public void onItemRangeChanged(int s, int n) { rebuildLater(); }
            @Override public void onItemRangeInserted(int s, int n) { rebuildLater(); }
            @Override public void onItemRangeRemoved(int s, int n) { rebuildLater(); }
            @Override public void onItemRangeMoved(int f, int t, int n) { rebuildLater(); }
        });
        rows = new CleanRows(act, this::setRows);
        media = new CleanMedia(act, this::showMedia);
        ps5 = new CleanPs5(act, new CleanPs5.Listener() {
            @Override public void ps5On(String id) { showPs(id); }
            @Override public void inputsChanged() {
                rebuildLater();
                shownPosition = -1;   // подпись PS5 над доком: «включена» / «спит»
                main.post(() -> render(false));
            }
        });
        ps5.start();
        updateDate();
        rebuild();
    }

    // ---- жизненный цикл (из MainActivity) ----

    void onResume() {
        resumed = true;
        requestFocus();
        main.removeCallbacks(minuteTick);
        main.removeCallbacks(weatherTick);
        minuteTick.run();
        weatherTick.run();
        if (!panelOpen) panel.refresh();   // капсула: вход и стиль Ambilight
        rows.start();
        media.start();
        render(false);
    }

    void onPause() {
        resumed = false;
        main.removeCallbacks(holdTimer);
        holdArmed = false;
        movingKey = null;   // MainActivity заканчивает перестановку при уходе с экрана
        main.removeCallbacks(minuteTick);
        main.removeCallbacks(weatherTick);
        rows.stop();
        media.stop();
        showPs(null);
    }

    void onDestroy() {
        onPause();
        main.removeCallbacks(rebuildSoon);
        weather.shutdown();
        joint.shutdown();
        rows.shutdown();
        ps5.stop();
        art.shutdown();
    }

    /** Home, когда главный экран уже на виду: первое приложение дока, всё наверх. */
    void goHome() {
        zone = dockPos.isEmpty() ? GRID : DOCK;
        di = home();
        gi = 0;
        ci = 0;
        ni = 0;
        render(true);
    }

    // ---- клавиши ----

    /** true — клавиша наша. Громкость, каналы и прочее идут дальше как раньше. */
    boolean dispatchKey(KeyEvent e) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (dark) {
            // «Только звук» без экрана Philips: любая кнопка возвращает картинку, сама кнопка больше ничего не делает.
            if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                    || code == KeyEvent.KEYCODE_VOLUME_MUTE) return false;
            if (down) wake();
            return true;
        }
        if (psInput != null) {
            // Предложение PS5: OK — переключиться, любая стрелка или Назад — остаться.
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    if (down && e.getRepeatCount() == 0) {
                        String id = psInput;
                        showPs(null);
                        switchInput(id);
                    }
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_BACK:
                case KeyEvent.KEYCODE_ESCAPE:
                    if (down) showPs(null);
                    return true;
                default:
                    break;
            }
        }
        if (panelOpen) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down) panel.key(code);
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    if (down && e.getRepeatCount() == 0) panel.key(code);
                    return true;
                case KeyEvent.KEYCODE_BACK:
                case KeyEvent.KEYCODE_ESCAPE:
                    if (!down && !e.isCanceled()) panel.key(code);
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    return true;
                default:
                    return false;
            }
        }
        boolean okKey = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (okKey && !down && holdFired) {
            // Отпустили OK, которым подняли плитку: это не нажатие.
            holdFired = false;
            return true;
        }
        if (movingKey != null && !host.isMoving()) movingKey = null;
        if (movingKey != null) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down) moveCarried(code);
                    return true;
                case KeyEvent.KEYCODE_BACK:
                case KeyEvent.KEYCODE_ESCAPE:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    if (!down) endMove();
                    return true;
                default:
                    return false;
            }
        }
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) move(code);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (zone != DOCK && zone != GRID) {
                    if (down && e.getRepeatCount() == 0) ok();
                    return true;
                }
                // Плитки: OK — на отпускание, удержание поднимает плитку.
                if (down) {
                    if (e.getRepeatCount() == 0) {
                        holdArmed = true;
                        holdFired = false;
                        holdDown = e.getDownTime();
                        main.removeCallbacks(holdTimer);
                        main.postDelayed(holdTimer, HOLD_MS);
                    } else if (holdArmed && e.getEventTime() - holdDown >= HOLD_MS) {
                        fireHold();
                    }
                } else {
                    main.removeCallbacks(holdTimer);
                    if (holdArmed && !e.isCanceled()) ok();
                    holdArmed = false;
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                if (!down && !e.isCanceled()) back();
                return true;
            case KeyEvent.KEYCODE_MENU:
                if (!down && !e.isCanceled()) host.openLauncherSettings();
                return true;
            case KeyEvent.KEYCODE_PROG_GREEN:
                if (down && e.getRepeatCount() == 0) nextWall();
                return true;
            default:
                return false;
        }
    }

    private void fireHold() {
        main.removeCallbacks(holdTimer);
        if (!holdArmed) return;
        holdArmed = false;
        holdFired = true;
        int position = zone == DOCK ? at(dockPos, di) : zone == GRID ? at(gridPos, gi) : -1;
        String key = position >= 0 ? adapter.keyAt(position) : null;
        if (key == null || !host.beginMove(key)) return;
        movingKey = key;
        toast(act.getString(R.string.clean_move_hint));
        render(true);
    }

    /**
     * Шаг поднятой плитки. В AppAdapter док — позиции до dockSlots(), дальше сетка по COLS в ряд; плитка PS5
     * в доке не из AppAdapter и не двигается. Влево-вправо — на соседнее место, вверх-вниз — на ряд.
     */
    private void moveCarried(int code) {
        int from = adapter.positionOf(movingKey), n = adapter.movableCount(), slots = adapter.dockSlots();
        if (from < 0 || from >= n) return;
        int to;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) to = from - 1;
        else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) to = from + 1;
        else if (code == KeyEvent.KEYCODE_DPAD_UP) {
            if (from < slots) return;
            int g = from - slots;
            to = g < COLS ? Math.min(g, slots - 1) : from - COLS;
        } else {
            if (from < slots) to = slots + from;
            else if (from + COLS < n) to = from + COLS;
            else to = (from - slots) / COLS < (n - 1 - slots) / COLS ? n - 1 : from;
        }
        if (to < 0 || to >= n || to == from) return;
        host.moveTo(to);
    }

    private void endMove() {
        movingKey = null;
        host.endMove();
        render(true);
    }

    private static final int TILE_PITCH = TILE_W + GAP;

    private void move(int code) {
        boolean up = code == KeyEvent.KEYCODE_DPAD_UP, downKey = code == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT, right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        switch (zone) {
            case DOCK:
                if (left && di > 0) di--;
                else if (right && di < dockPos.size() - 1) di++;
                else if (up) zone = CAPS;
                else if (downKey) below(DOCK, di * TILE_PITCH);
                break;
            case CONT:
                if (left && ci > 0) ci--;
                else if (right && ci < contTrack.size() - 1) ci++;
                else if (up) above(CONT, contTrack.screenX(ci));
                else if (downKey) below(CONT, contTrack.screenX(ci));
                break;
            case NEW:
                if (left && ni > 0) ni--;
                else if (right && ni < newTrack.size() - 1) ni++;
                else if (up) above(NEW, newTrack.screenX(ni));
                else if (downKey) below(NEW, newTrack.screenX(ni));
                break;
            case GRID: {
                int col = gi % COLS;
                if (left && col > 0) gi--;
                else if (right && col < COLS - 1 && gi + 1 < gridPos.size()) gi++;
                else if (up) {
                    if (gi >= COLS) gi -= COLS;
                    else above(GRID, gi * TILE_PITCH);
                } else if (downKey) {
                    if (gi + COLS < gridPos.size()) gi += COLS;
                    else if ((gridPos.size() - 1) / COLS > gi / COLS) gi = gridPos.size() - 1;
                }
                break;
            }
            case NP:
                if (right) zone = CAPS;
                else if (downKey) zone = dockPos.isEmpty() ? GRID : DOCK;
                break;
            default:   // CAPS
                if (left && npCap.getVisibility() == VISIBLE) zone = NP;
                else if (downKey) zone = dockPos.isEmpty() ? GRID : DOCK;
                break;
        }
        render(true);
    }

    /** Вниз из полосы `from`: в следующую непустую, ближе всего к той же точке по горизонтали (x — в пикселях макета). */
    private void below(int from, int x) {
        if (from == DOCK && contTrack != null) { zone = CONT; ci = contTrack.nearest(x); }
        else if (from != NEW && from != GRID && newTrack != null) { zone = NEW; ni = newTrack.nearest(x); }
        else if (from != GRID && !gridPos.isEmpty()) { zone = GRID; gi = near(x, TILE_PITCH, Math.min(COLS, gridPos.size())); }
    }

    /** Вверх из полосы `from`: в предыдущую непустую, док или капсулу. */
    private void above(int from, int x) {
        if (from == GRID && newTrack != null) { zone = NEW; ni = newTrack.nearest(x); }
        else if ((from == GRID || from == NEW) && contTrack != null) { zone = CONT; ci = contTrack.nearest(x); }
        else if (!dockPos.isEmpty()) { zone = DOCK; di = near(x, TILE_PITCH, dockPos.size()); }
        else zone = CAPS;
    }

    private static int near(int x, int pitch, int size) {
        return Math.max(0, Math.min(Math.round(x / (float) pitch), size - 1));
    }

    private void ok() {
        if (zone == CAPS) {
            openPanel();
            return;
        }
        if (zone == NP) {
            media.toggle();
            return;
        }
        if (zone == CONT || zone == NEW) {
            CleanTrack t = zone == CONT ? contTrack : newTrack;
            int i = zone == CONT ? ci : ni;
            if (t != null && i >= 0 && i < t.row.items.size()) openProgram(t.row.items.get(i));
            return;
        }
        int position = zone == DOCK ? at(dockPos, di) : at(gridPos, gi);
        if (position == PS_POS) {
            if (psTile != null) switchInput(psTile);
            return;
        }
        if (position < 0) return;
        String pkg = adapter.packageAt(position);
        adapter.open(position);
        if (pkg != null) LastOpened.record(act, pkg);
    }

    private void back() {
        if (zone == CONT || zone == NEW) { ci = 0; ni = 0; }
        if (zone == DOCK) di = home();
        else zone = dockPos.isEmpty() ? GRID : DOCK;
        if (zone == GRID) gi = 0;
        render(true);
    }

    private boolean open(Intent i) {
        try {
            act.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    /** Карточка полосы: её intent_uri (как у лаунчера Google TV), иначе просто приложение. */
    private void openProgram(CleanRows.Program p) {
        Intent i = null;
        if (p.intentUri != null) {
            try {
                i = Intent.parseUri(p.intentUri, Intent.URI_INTENT_SCHEME);
                i.setSelector(null);
                // Данные пришли от чужого приложения: никаких выданных им прав на наши URI.
                i.setFlags(i.getFlags() & ~(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION));
            } catch (Exception e) {
                i = null;
            }
        }
        boolean ok = i != null && open(i);
        if (!ok && p.pkg != null) {
            PackageManager pm = act.getPackageManager();
            Intent l = pm.getLeanbackLaunchIntentForPackage(p.pkg);
            if (l == null) l = pm.getLaunchIntentForPackage(p.pkg);
            ok = l != null && open(l);
        }
        if (ok && p.pkg != null) LastOpened.record(act, p.pkg);
        else if (!ok) toast(act.getString(R.string.clean_open_failed));
    }

    // ---- смена входа ----

    /** Вход HDMI: пауза тому, что играет, и переход. Спящее CEC-устройство будит сам переход (MainActivity.putCecAddress). */
    private void switchInput(String id) {
        TvInputManager tim = (TvInputManager) act.getSystemService(Context.TV_INPUT_SERVICE);
        if (tim != null) {
            try {
                TvInputInfo info = tim.getTvInputInfo(id);
                String port = info == null ? null : info.getParentId();
                if (port != null && tim.getInputState(port) == TvInputManager.INPUT_STATE_CONNECTED_STANDBY) {
                    Log.i(CleanPs5.TAG, "waking " + id);
                }
            } catch (RuntimeException ignored) {
            }
        }
        media.pauseAll();
        host.openInput(id);
    }

    // ---- полосы под доком ----

    private void setRows(CleanRows.Row cont, CleanRows.Row fresh) {
        if (contTrack != null) apps.removeView(contTrack);
        if (newTrack != null) apps.removeView(newTrack);
        contTrack = cont == null || cont.items.isEmpty() ? null : new CleanTrack(act, ui, art, cont);
        newTrack = fresh == null || fresh.items.isEmpty() ? null : new CleanTrack(act, ui, art, fresh);
        int y = SEC_TOP;
        contTop = newTop = -1;
        if (contTrack != null) {
            ui.put(apps, contTrack, SAFE_X, y, 1920 - 2 * SAFE_X, contTrack.height());
            contTop = y;
            y += contTrack.height() + SEC_GAP;
        }
        if (newTrack != null) {
            ui.put(apps, newTrack, SAFE_X, y, 1920 - 2 * SAFE_X, newTrack.height());
            newTop = y;
            y += newTrack.height() + SEC_GAP;
        }
        appsTop = y;
        ((LayoutParams) gridBox.getLayoutParams()).topMargin = px(appsTop);
        gridBox.requestLayout();
        if (zone == CONT && contTrack == null) zone = newTrack != null ? NEW : DOCK;
        if (zone == NEW && newTrack == null) zone = contTrack != null ? CONT : DOCK;
        if (zone == DOCK && dockPos.isEmpty()) zone = GRID;
        if (contTrack != null) ci = clamp(ci, contTrack.size());
        if (newTrack != null) ni = clamp(ni, newTrack.size());
        sizeScroller();
        render(false);
    }

    private void sizeScroller() {
        int lines = (gridPos.size() + COLS - 1) / COLS;
        int height = Math.max(1080, appsTop + SEC_HEAD + lines * PITCH + SAFE_Y);
        contentH = height;
        scroller.getLayoutParams().height = px(height);
        apps.getLayoutParams().height = px(height);
        scroller.requestLayout();
    }

    // ---- «Сейчас играет» ----

    private void showMedia(CleanMedia.Now now) {
        npNow = now;
        if (now == null) {
            npCap.setVisibility(GONE);
            if (zone == NP) zone = CAPS;
            render(false);
            return;
        }
        npIcon.setImageDrawable(now.icon);
        npPlay.setImageResource(now.playing ? R.drawable.clean_ic_pause : R.drawable.clean_ic_play);
        npCap.setVisibility(VISIBLE);
        render(false);
    }

    private void paintMedia(boolean focused) {
        if (npNow == null) return;
        SpannableStringBuilder b = new SpannableStringBuilder(npNow.title);
        b.setSpan(new ForegroundColorSpan(focused ? 0xFF111111 : T2), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (npNow.artist != null && !npNow.artist.isEmpty()) {
            int s = b.length();
            b.append(" · ").append(npNow.artist);
            b.setSpan(new ForegroundColorSpan(focused ? 0x8C000000 : T2), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        npText.setText(b);
        npPlay.setColorFilter(focused ? 0xFF111111 : T2);
        npCap.setBackground(round(32, focused ? 0xE6FFFFFF : 0x14FFFFFF));
    }

    // ---- PS5 включилась ----

    /** Карточка как панель: отступ 12, скругление 32; значок 56 в отступе → 20; текст через 16. */
    private LinearLayout buildPsBanner() {
        LinearLayout b = new LinearLayout(act);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(px(12), px(12), px(12 + 16), px(12));
        GradientDrawable bg = round(32, CleanUi.SURFACE);
        bg.setStroke(Math.max(1, px(1)), CleanUi.LINE);
        b.setBackground(bg);
        b.setElevation(px(24));
        FrameLayout pl = new FrameLayout(act);
        GradientDrawable blue = new GradientDrawable(Orientation.TL_BR, new int[]{0xFF1D6FE6, 0xFF0A49B0, 0xFF032A6E});
        blue.setCornerRadius(20 * k);
        pl.setBackground(blue);
        ImageView logo = new ImageView(act);
        logo.setImageResource(R.drawable.clean_ic_playstation);
        pl.addView(logo, new LayoutParams(px(32), px(32), Gravity.CENTER));
        b.addView(pl, new LinearLayout.LayoutParams(px(56), px(56)));
        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams txl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        txl.leftMargin = px(16);
        b.addView(tx, txl);
        TextView t1 = text(600, 20, T1, -0.01f);
        t1.setText(R.string.clean_ps5_on);
        TextView t2 = text(400, 18, T2, -0.01f);
        t2.setText(R.string.clean_ps5_on_hint);
        tx.addView(t1, lineParams(t1, 24, 20));
        tx.addView(t2, lineParams(t2, 24, 18));
        b.setAlpha(0f);
        b.setVisibility(GONE);
        LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        lp.topMargin = px(SAFE_Y + 80 + 24);
        lp.rightMargin = px(SAFE_X);
        addView(b, lp);
        return b;
    }

    /** Строка в вертикальном LinearLayout: высота строки lineH, базовая линия по макету (строки идут подряд). */
    private LinearLayout.LayoutParams lineParams(TextView t, float lineH, float fs) {
        Paint.FontMetricsInt fm = t.getPaint().getFontMetricsInt();
        int baseline = Math.round(base(0, lineH, fs) * k);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = baseline + fm.ascent;
        lp.bottomMargin = px(lineH) - (baseline + fm.descent);
        return lp;
    }

    /** id — вход PS5, null — убрать. Показываем только на виду, без панели и чёрного экрана. */
    private void showPs(String id) {
        main.removeCallbacks(psHide);
        if (id != null) {
            Log.i(CleanPs5.TAG, "banner " + id + " resumed=" + resumed + " panel=" + panelOpen + " dark=" + dark);
            if (!resumed || panelOpen || dark) return;
            psInput = id;
            psb.setVisibility(VISIBLE);
            psb.setTranslationY(-px(12));
            psb.animate().cancel();
            psb.animate().alpha(1f).translationY(0).setDuration(D_PANEL).setInterpolator(EASE).start();
            main.postDelayed(psHide, PS_SHOW_MS);
            return;
        }
        if (psInput == null) return;
        psInput = null;
        psb.animate().cancel();
        psb.animate().alpha(0f).translationY(-px(12)).setDuration(D_PANEL).setInterpolator(EASE)
                .withEndAction(() -> { if (psInput == null) psb.setVisibility(GONE); }).start();
    }

    // ---- пункт управления ----

    private void openPanel() {
        panelOpen = true;
        showPs(null);
        panel.open();
        fade(scrim, 1f, D_PANEL);
        fade(capRow, 0f, D_PANEL);
    }

    private void closePanel() {
        if (!panelOpen) return;
        panelOpen = false;
        panel.close();
        fade(scrim, 0f, D_PANEL);
        fade(capRow, 1f, D_PANEL);
        zone = CAPS;
        render(true);
    }

    private void showCapsule(String input, String amb) {
        // Как в прототипе: PS5 в капсуле — её логотип и короткое имя.
        // Панель может позвать это из своего конструктора (panel ещё null) или до того, как прочитала входы.
        int icon = panel == null ? R.drawable.clean_ic_hdmi : panel.inputIcon();
        String low = input.toLowerCase(Locale.ROOT);
        if (low.contains("playstation") || low.contains("ps5")) icon = R.drawable.clean_ic_playstation;
        caps.get(0).set(icon == R.drawable.clean_ic_playstation ? "PS5" : input, icon);
        caps.get(1).set(amb);
    }

    private final Runnable hideToast = this::hideToast;

    private void hideToast() {
        fade(toastView, 0f, D_PANEL);
    }

    void toast(String text) {
        if (text == null || text.isEmpty()) return;
        toastView.setText(text);
        toastView.setTranslationY(px(16));
        toastView.animate().cancel();
        toastView.animate().alpha(1f).translationY(0).setDuration(D_PANEL).setInterpolator(EASE).start();
        main.removeCallbacks(hideToast);
        main.postDelayed(hideToast, text.length() > 40 ? 4000 : 1700);   // длинную подсказку успеть прочитать
    }

    /** «Только звук»: родное выключение экрана Philips, а если его нет — чёрный экран до любой кнопки. */
    private void soundOnly() {
        if (open(new Intent("org.droidtv.action.CHANGE_SCREEN_OFF_ON"))) return;
        dark = true;
        blackout.setVisibility(VISIBLE);
        blackoutText.setAlpha(0f);
        fade(blackout, 1f, 400);
        blackoutText.animate().alpha(1f).setStartDelay(2400).setDuration(400).withEndAction(() ->
                blackoutText.animate().alpha(0f).setStartDelay(5600).setDuration(400).start()).start();
    }

    private void wake() {
        dark = false;
        blackoutText.animate().cancel();
        blackout.animate().cancel();
        blackout.animate().alpha(0f).setDuration(400).setInterpolator(EASE)
                .withEndAction(() -> blackout.setVisibility(GONE)).start();
    }

    // ---- плитки ----

    private void rebuildLater() {
        main.removeCallbacks(rebuildSoon);
        main.post(rebuildSoon);
    }

    /** Плитки заново из AppAdapter; фокус остаётся на том же приложении. Если ничего не поменялось — ничего. */
    private void rebuild() {
        List<Integer> dock = new ArrayList<>(), grid = new ArrayList<>();
        StringBuilder sig = new StringBuilder();
        int slots = adapter.dockSlots();
        for (int p = 0; p < adapter.appCount(); p++) {
            AppAdapter.Entry e = adapter.entryAt(p);
            if (e == null || e.kind == AppAdapter.Entry.EMPTY) continue;
            (p < slots ? dock : grid).add(p);
            sig.append(p < slots ? 'd' : 'g').append(adapter.keyAt(p)).append('|').append(e.label)
                    .append('|').append(System.identityHashCode(e.banner)).append('\n');
        }
        String ps = ps5 == null ? null : ps5.find();
        if (ps != null) {
            dock.add(0, PS_POS);
            sig.append("ps|").append(ps).append('\n');
        }
        if (sig.toString().equals(signature)) return;
        psTile = ps;
        signature = sig.toString();
        String keep = focusedKey();
        // Приложения дока при запуске иногда приходят вторым заходом (плитка PS5 есть сразу): фокус ещё не трогали.
        boolean dockArrived = !hasApps(dockPos) && hasApps(dock)
                && (zone == GRID && gi == 0 || zone == DOCK && (keep == null || PS_KEY.equals(keep)));

        for (Tile t : dockTiles) scroller.removeView(t);
        for (Tile t : gridTiles) gridBox.removeView(t);
        for (TextView c : gridCaps) gridBox.removeView(c);
        dockTiles.clear();
        gridTiles.clear();
        gridCaps.clear();
        dockPos.clear();
        dockPos.addAll(dock);
        gridPos.clear();
        gridPos.addAll(grid);

        for (int i = 0; i < dockPos.size(); i++) {
            Tile t = dockPos.get(i) == PS_POS ? new Tile() : new Tile(adapter.entryAt(dockPos.get(i)));
            place(scroller, t, SAFE_X + i * (TILE_W + GAP), px(DOCK_TOP), px(TILE_W), px(TILE_H));
            dockTiles.add(t);
        }
        for (int i = 0; i < gridPos.size(); i++) {
            int x = SAFE_X + (i % COLS) * (TILE_W + GAP), y = SEC_HEAD + (i / COLS) * PITCH;
            Tile t = new Tile(adapter.entryAt(gridPos.get(i)));
            place(gridBox, t, x, px(y), px(TILE_W), px(TILE_H));
            gridTiles.add(t);
            TextView c = text(400, 18, T1, 0f);
            c.setText(adapter.labelAt(gridPos.get(i)));
            c.setGravity(Gravity.CENTER_HORIZONTAL);
            c.setEllipsize(TextUtils.TruncateAt.END);
            c.setAlpha(0f);
            place(gridBox, c, x - 16, top(c, base(y + TILE_H + 16, 24, 18)), px(TILE_W + 32), LayoutParams.WRAP_CONTENT);
            gridCaps.add(c);
        }
        sizeScroller();

        // Фокус — на прежнее приложение, если оно осталось.
        int kd = indexOfKey(dockPos, keep), kg = indexOfKey(gridPos, keep);
        if (kd >= 0) { di = kd; if (zone == GRID) zone = DOCK; }
        else if (kg >= 0) { gi = kg; zone = zone == CAPS ? CAPS : GRID; }
        di = clamp(di, dockPos.size());
        gi = clamp(gi, gridPos.size());
        if (zone == DOCK && dockPos.isEmpty()) zone = GRID;
        if (dockArrived) { zone = DOCK; di = home(); }
        shownPosition = -1;
        render(false);
    }

    private String focusedKey() {
        if (movingKey != null) return movingKey;   // AppAdapter уже переставил плитку, dockPos ещё старый
        if (zone == DOCK) return keyOf(at(dockPos, di));
        if (zone == GRID) return keyOf(at(gridPos, gi));
        return keyOf(at(dockPos, di));
    }

    private int indexOfKey(List<Integer> list, String key) {
        if (key == null) return -1;
        for (int i = 0; i < list.size(); i++) if (key.equals(keyOf(list.get(i)))) return i;
        return -1;
    }

    /** Куда встаёт фокус дока по умолчанию: первое приложение, плитка PS5 — шаг левее. */
    private int home() {
        return dockPos.size() > 1 && dockPos.get(0) == PS_POS ? 1 : 0;
    }

    private static boolean hasApps(List<Integer> list) {
        for (int p : list) if (p >= 0) return true;
        return false;
    }

    private String keyOf(int position) {
        return position == PS_POS ? PS_KEY : adapter.keyAt(position);
    }

    private static int at(List<Integer> list, int i) {
        return i >= 0 && i < list.size() ? list.get(i) : -1;
    }

    private static int clamp(int i, int size) {
        return Math.max(0, Math.min(i, size - 1));
    }

    // ---- отрисовка состояния ----

    private void render(boolean animate) {
        for (int i = 0; i < dockTiles.size(); i++) {
            dockTiles.get(i).focus(zone == DOCK && i == di, animate);
            dockTiles.get(i).setAlpha(movingKey == null || movingKey.equals(keyOf(dockPos.get(i))) ? 1f : 0.45f);
        }
        for (int i = 0; i < gridTiles.size(); i++) {
            boolean f = zone == GRID && i == gi;
            gridTiles.get(i).focus(f, animate);
            gridTiles.get(i).setAlpha(movingKey == null || movingKey.equals(keyOf(gridPos.get(i))) ? 1f : 0.45f);
            fade(gridCaps.get(i), f ? 1f : 0f, animate ? D_FOCUS : 0);
        }
        if (contTrack != null) contTrack.focus(zone == CONT ? ci : -1, ci, animate);
        if (newTrack != null) newTrack.focus(zone == NEW ? ni : -1, ni, animate);
        boolean npF = zone == NP && !panelOpen && npCap.getVisibility() == VISIBLE;
        paintMedia(npF);
        npCap.setPivotX(npCap.getWidth() / 2f);
        npCap.setPivotY(npCap.getHeight() / 2f);
        float ns = npF ? 1.04f : 1f;
        if (animate) npCap.animate().scaleX(ns).scaleY(ns).setDuration(D_FOCUS).setInterpolator(EASE).start();
        else { npCap.setScaleX(ns); npCap.setScaleY(ns); }
        boolean capF = zone == CAPS && !panelOpen;
        for (CapItem c : caps) c.dark(capF);
        capsule.setBackground(round(32, capF ? 0xE6FFFFFF : 0x14FFFFFF));
        capDiv.setBackgroundColor(capF ? 0x1F000000 : 0x1FFFFFFF);
        capsule.setPivotX(capsule.getWidth() / 2f);
        capsule.setPivotY(capsule.getHeight() / 2f);
        float cs = capF ? 1.04f : 1f;
        if (animate) capsule.animate().scaleX(cs).scaleY(cs).setDuration(D_FOCUS).setInterpolator(EASE).start();
        else { capsule.setScaleX(cs); capsule.setScaleY(cs); }

        int dockPosition = at(dockPos, di);
        if (dockPosition >= 0 || dockPosition == PS_POS) setShelf(dockPosition, di, animate);

        int secTop = zone == CONT ? contTop : zone == NEW ? newTop : zone == GRID ? appsTop + (gi / COLS) * PITCH : -1;
        boolean g = secTop >= 0;
        // Секция встаёт к верху экрана, но не дальше конца ленты: у нижних рядов сетки снизу не остаётся пустоты.
        int y = g ? -px(Math.min(secTop - SAFE_Y, contentH - 1080)) : 0;
        if (animate) {
            scroller.animate().translationY(y).setDuration(D_SCROLL).setInterpolator(EASE).start();
        } else {
            scroller.animate().cancel();
            scroller.setTranslationY(y);
        }
        if (g != below || !animate) {
            below = g;
            int d = animate ? D_PANEL : 0;
            fade(header, g ? 0f : 1f, d);
            fade(shelf, g ? 0f : 1f, d);
            fade(apps, g ? 1f : PEEK, d);
        }
    }

    private static void fade(View v, float to, int duration) {
        v.animate().cancel();
        if (duration == 0) v.setAlpha(to);
        else v.animate().alpha(to).setDuration(duration).setInterpolator(EASE).start();
    }

    /** Название и подпись приложения в фокусе дока: старое уходит в сторону движения, новое приходит. */
    private void setShelf(int position, int idx, boolean animate) {
        if (position == shownPosition) return;
        int dir = shownIdx < 0 || !animate ? 0 : Integer.signum(idx - shownIdx);
        shownPosition = position;
        shownIdx = idx;
        boolean ps = position == PS_POS;
        String t = ps ? "PlayStation 5" : adapter.labelAt(position);
        String s = ps ? psState() : subtitle(adapter.packageAt(position));
        title.animate().cancel();
        sub.animate().cancel();
        if (dir == 0) {
            title.setText(t);
            sub.setText(s);
            for (View v : new View[]{title, sub}) { v.setAlpha(1f); v.setTranslationX(0f); }
            return;
        }
        float off = px(16);
        sub.animate().alpha(0f).translationX(-dir * off).setDuration(D_OUT).setInterpolator(EASE).start();
        title.animate().alpha(0f).translationX(-dir * off).setDuration(D_OUT).setInterpolator(EASE).withEndAction(() -> {
            title.setText(t);
            sub.setText(s);
            for (View v : new View[]{title, sub}) {
                v.setTranslationX(dir * off);
                v.animate().alpha(1f).translationX(0f).setDuration(D_PANEL).setInterpolator(EASE).start();
            }
        }).start();
    }

    /** Подпись PS5 над доком: «Включена» или «Спит — OK разбудит». */
    private String psState() {
        return psTile != null && ps5.asleep(psTile) ? act.getString(R.string.clean_ps5_asleep) : act.getString(R.string.clean_ps5_awake);
    }

    private String subtitle(String pkg) {
        long when = LastOpened.get(act, pkg);
        if (when <= 0) return "";
        String d = LastOpened.describe(act, when);
        if (d.isEmpty()) return "";
        return act.getString(R.string.clean_opened, Character.toLowerCase(d.charAt(0)) + d.substring(1));
    }

    // ---- шапка ----

    private void updateDate() {
        String d = new SimpleDateFormat("EEEE, d MMMM", new Locale("ru")).format(new Date());
        date.setText(d.isEmpty() ? d : Character.toUpperCase(d.charAt(0)) + d.substring(1));
    }

    private void showWeather(CleanWeather.Now now) {
        wxIcon.setImageResource(now.icon);
        SpannableStringBuilder b = new SpannableStringBuilder();
        b.append(now.temp, new CleanType.WeightSpan(CleanType.inter(act, 500)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new ForegroundColorSpan(T1), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.append("  ").append(now.text);
        if (!now.forecast.isEmpty()) {
            int s = b.length();
            b.append("  · ").append(now.forecast);
            b.setSpan(new ForegroundColorSpan(T3), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        wxText.setText(b);
        wxIcon.setVisibility(VISIBLE);
        wxText.setVisibility(VISIBLE);
    }

    // ---- обои ----

    private void nextWall() {
        wallIndex = (wallIndex + 1) % WALLS.length;
        state().edit().putInt(KEY_WALL, wallIndex).apply();
        showWall();
    }

    private void showWall() {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;   // 565 вернул бы полосы, ради которых зерно и запекали
        o.inScaled = false;
        wall.setImageBitmap(BitmapFactory.decodeResource(getResources(), WALLS[wallIndex], o));
    }

    private SharedPreferences state() {
        return act.getSharedPreferences(STATE, Context.MODE_PRIVATE);
    }

    // ---- помощники макета ----

    private int px(float design) {
        return Math.round(design * k);
    }

    /** Базовая линия одной строки CSS: верх строки, её высота и кегль (Inter: ascent .96875, descent .2421875). */
    private static float base(float lineTop, float lineH, float fs) {
        return lineTop + lineH / 2f + 0.36328f * fs;
    }

    /** Отступ сверху (px экрана), при котором первая базовая линия текста встаёт на baseline макета. */
    private int top(TextView t, float baseline) {
        Paint.FontMetricsInt fm = t.getPaint().getFontMetricsInt();
        return Math.round(baseline * k) + fm.ascent;
    }

    private TextView text(int weight, float size, int color, float tracking) {
        TextView t = new TextView(act);
        style(t, weight, size, color, tracking);
        return t;
    }

    private void style(TextView t, int weight, float size, int color, float tracking) {
        t.setTypeface(CleanType.inter(act, weight));
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * k);
        t.setTextColor(color);
        t.setLetterSpacing(tracking);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
    }

    private void place(ViewGroup parent, View v, int x, int topPx) {
        place(parent, v, x, topPx, LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    /** x — в пикселях макета, остальное уже в пикселях экрана. */
    private void place(ViewGroup parent, View v, int x, int topPx, int w, int h) {
        LayoutParams lp = new LayoutParams(w, h, Gravity.TOP | Gravity.START);
        lp.leftMargin = px(x);
        lp.topMargin = topPx;
        parent.addView(v, lp);
    }

    private GradientDrawable round(float radius, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(radius * k);
        d.setColor(color);
        return d;
    }

    private static Drawable copy(Drawable d) {
        if (d == null) return null;
        Drawable.ConstantState cs = d.getConstantState();
        return cs != null ? cs.newDrawable().mutate() : d;
    }

    /** Плитка 256×144: баннер приложения, без фокуса чуть темнее (12 %) с тонкой линией, в фокусе крупнее с белой. */
    private final class Tile extends FrameLayout {
        private final View rest, ring;
        private boolean focused;

        /** Плитка PS5: синий радиальный градиент и логотип PS5 по центру. Порт не пишем — и так ясно, что по HDMI. */
        Tile() {
            super(act);
            clip();
            GradientDrawable bg = new GradientDrawable();
            bg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
            bg.setColors(new int[]{0xFF1D6FE6, 0xFF0A49B0, 0xFF032A6E});
            bg.setGradientCenter(0.2f, 0f);
            bg.setGradientRadius(px(TILE_W) * 1.2f);
            setBackground(bg);
            ImageView logo = new ImageView(act);
            logo.setImageResource(R.drawable.clean_ic_ps5);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(logo, new LayoutParams(px(96), px(96), Gravity.CENTER));
            rest = restView();
            ring = ringView();
        }

        private void clip() {
            final float r = R_TILE * k;
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
                }
            });
            setClipToOutline(true);
        }

        private View restView() {
            View v = new View(act);
            GradientDrawable rd = round(R_TILE, 0x1F000000);
            rd.setStroke(Math.max(1, px(1)), 0x0FFFFFFF);
            v.setBackground(rd);
            addView(v, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            return v;
        }

        private View ringView() {
            View v = new View(act);
            GradientDrawable fd = round(R_TILE, 0);
            fd.setStroke(px(2), 0xD9FFFFFF);
            v.setBackground(fd);
            v.setAlpha(0f);
            addView(v, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            return v;
        }

        Tile(AppAdapter.Entry e) {
            super(act);
            clip();
            if (e.banner != null) {
                ImageView art = new ImageView(act);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setImageDrawable(copy(e.banner));
                addView(art, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            } else {
                // Нет баннера: значок и название на тёмной плашке.
                setBackgroundColor(0xFF1F1F25);
                LinearLayout face = new LinearLayout(act);
                face.setOrientation(LinearLayout.HORIZONTAL);
                face.setGravity(Gravity.CENTER);
                face.setPadding(px(16), 0, px(16), 0);
                ImageView icon = new ImageView(act);
                icon.setImageDrawable(copy(e.icon));
                face.addView(icon, new LinearLayout.LayoutParams(px(56), px(56)));
                TextView name = text(600, 22, T1, -0.01f);
                name.setText(e.label);
                name.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                nlp.leftMargin = px(12);
                face.addView(name, nlp);
                addView(face, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }
            rest = restView();
            ring = ringView();
        }

        void focus(boolean f, boolean animate) {
            if (f == focused && animate) return;
            focused = f;
            float s = f ? 1.06f : 1f, z = f ? px(16) : 0f;
            animate().cancel();
            rest.animate().cancel();
            ring.animate().cancel();
            if (!animate) {
                setScaleX(s);
                setScaleY(s);
                setTranslationZ(z);
                rest.setAlpha(f ? 0f : 1f);
                ring.setAlpha(f ? 1f : 0f);
                return;
            }
            animate().scaleX(s).scaleY(s).translationZ(z).setDuration(D_FOCUS).setInterpolator(EASE).start();
            rest.animate().alpha(f ? 0f : 1f).setDuration(D_FOCUS).setInterpolator(EASE).start();
            ring.animate().alpha(f ? 1f : 0f).setDuration(D_FOCUS).setInterpolator(EASE).start();
        }
    }

    /** Половина капсулы: значок 24 и подпись 20. В фокусе вся капсула белая (0.9), текст тёмный. */
    private final class CapItem extends LinearLayout {
        private final ImageView icon;
        private final TextView label;

        CapItem(int iconRes, String text) {
            super(act);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(px(12), 0, px(12), 0);
            icon = new ImageView(act);
            icon.setImageResource(iconRes);
            icon.setColorFilter(T2);
            addView(icon, new LayoutParams(px(24), px(24)));
            label = CleanHome.this.text(400, 20, T2, -0.01f);
            label.setText(text);
            LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = px(8);
            addView(label, lp);
        }

        void set(String text) {
            label.setText(text);
        }

        void set(String text, int iconRes) {
            label.setText(text);
            icon.setImageResource(iconRes);
        }

        void dark(boolean d) {
            label.setTextColor(d ? 0xFF111111 : T2);
            icon.setColorFilter(d ? 0xFF111111 : T2);
        }
    }
}
