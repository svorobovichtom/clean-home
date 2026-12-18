package com.gathin.tvhome;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Пункт управления справа сверху (prototype/index.html, #cc в теме «Чистая»): шесть модулей 2×3 и страницы
 * «Источник» (входы и плавность), «Ambilight», «Wi‑Fi гостям». Ширина 448, отступ 12, модуль/строка 20,
 * панель 20 + 12 = 32. Ambilight, плавность и таймер сна — через JointSpace самого телевизора.
 */
@SuppressLint("ViewConstructor")
final class CleanPanel extends FrameLayout {
    static final int W = 448, PAD = 12, R_ITEM = 20, R_CC = 32, ROW = 56, IN_W = W - 2 * PAD;

    interface Owner {
        void closePanel();
        void toast(String text);
        void soundOnly();
        void openInput(String inputId);
        void openLiveTv();
        void panelState(String input, String ambilight);
    }

    // Ambilight: те же стили, что в родном меню Philips (порядок и номера — README, tv-state).
    // Подписи — res/values*/clean_strings.xml; порядок совпадает с номерами ниже.
    private final String[] CATS;
    private final String[][] STY;
    static final int[][] SWATCH = {null, null, {0xFFFF4A1C, 0xFF1E5EFF, 0xFF2FBF71, 0xFFFFD7A8, 0}};
    static final String[] VIDEO_SETTING = {"STANDARD", "NATURAL", "SPORTS", "VIVID", "GAME"};
    static final int[] AUDIO_ITEM = {101, 103, 107}, LOUNGE_ITEM = {201, 202, 203, 207, 208};
    /** {название, пояснение} для MOTION_ITEM. */
    private final String[][] MOTION;
    static final int[] MOTION_ITEM = {0, 3, 4};
    static final int[] SLEEP_MIN = {0, 30, 60, 90};

    private static final int ROOT = 0, INP = 1, AMB = 2, WIFI = 3;
    private static final int A_POWER = 1, A_CAT = 2, A_STY = 3, A_BRIGHT = 4, A_SAT = 5, A_NATIVE = 6,
            A_INPUT = 7, A_MOTION = 8, A_MOD = 9, A_WIFI = 10;

    private final Activity act;
    private final CleanUi ui;
    private final CleanJoint joint;
    private final Owner owner;
    private final FrameLayout[] pages = new FrameLayout[4];
    private final int[] heights = new int[4];
    private final List<List<Cell>>[] cells;
    private int page = ROOT, row, col;
    private ValueAnimator heightAnim;

    /** Состояние телевизора, как его знает панель (null — ещё не прочитано или нет связи). */
    private CleanJoint.State st;
    private int cat;                       // категория, открытая на странице Ambilight
    private final List<Input> inputs = new ArrayList<>();
    private String lastInput = "";

    private static final class Input {
        final String id, name, tag;
        final boolean ps, antenna;

        Input(String id, String name, String tag, boolean ps, boolean antenna) {
            this.id = id;
            this.name = name;
            this.tag = tag;
            this.ps = ps;
            this.antenna = antenna;
        }
    }

    /** Фокусируемый элемент страницы: фон меняется по фокусу и «выбрано». */
    private final class Cell {
        final View view;
        final GradientDrawable bg;
        final int rest, act, arg;
        boolean on, scale;
        final List<TextView> texts = new ArrayList<>();
        final List<ImageView> icons = new ArrayList<>();
        final List<View> onlyFocused = new ArrayList<>();
        int textRest = CleanUi.T1;

        Cell(View view, int rest, float radius, int act, int arg) {
            this.view = view;
            this.rest = rest;
            this.act = act;
            this.arg = arg;
            bg = ui.round(radius, rest);
            view.setBackground(bg);
        }

        void paint(boolean focused) {
            bg.setColor(focused ? CleanUi.FOCUS : on ? CleanUi.SURFACE_3 : rest);
            int tc = focused || on ? CleanUi.T1 : textRest;
            for (TextView t : texts) t.setTextColor(tc);
            for (View v : onlyFocused) v.setAlpha(focused ? 1f : 0f);
            if (scale) {
                float s = focused ? 1.02f : 1f;
                view.animate().scaleX(s).scaleY(s).setDuration(CleanUi.D_FOCUS).setInterpolator(CleanUi.EASE).start();
            }
        }
    }

    @SuppressWarnings("unchecked")
    CleanPanel(Activity act, CleanJoint joint, Owner owner) {
        super(act);
        this.act = act;
        this.ui = new CleanUi(act);
        this.joint = joint;
        this.owner = owner;
        android.content.res.Resources res = act.getResources();
        CATS = res.getStringArray(R.array.clean_amb_categories);
        STY = new String[][]{res.getStringArray(R.array.clean_amb_video), res.getStringArray(R.array.clean_amb_audio),
                res.getStringArray(R.array.clean_amb_color)};
        String[] motion = res.getStringArray(R.array.clean_motion), notes = res.getStringArray(R.array.clean_motion_notes);
        MOTION = new String[motion.length][];
        for (int i = 0; i < motion.length; i++) MOTION[i] = new String[]{motion[i], notes[i]};
        cells = new List[4];
        for (int i = 0; i < 4; i++) cells[i] = new ArrayList<>();
        GradientDrawable bg = ui.round(R_CC, CleanUi.SURFACE);
        bg.setStroke(Math.max(1, ui.px(1)), CleanUi.LINE);
        setBackground(bg);
        final float r = R_CC * ui.k;
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        setClipToOutline(true);
        setElevation(ui.px(32));
        for (int i = 0; i < 4; i++) {
            pages[i] = new FrameLayout(act);
            pages[i].setClipChildren(false);
            addView(pages[i], new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }
        lastInput = act.getSharedPreferences(CleanSecrets.PREFS, Activity.MODE_PRIVATE).getString("last_input", "");
        loadInputs();
        buildAll();
        setAlpha(0f);
        setVisibility(INVISIBLE);
    }

    // ---- открыть, закрыть, обновить ----

    void open() {
        page = ROOT;
        row = 0;
        col = 0;
        loadInputs();
        buildAll();
        showPage(ROOT, 0, false);
        setPivotX(ui.px(W));
        setPivotY(0);
        setScaleX(0.96f);
        setScaleY(0.96f);
        setVisibility(VISIBLE);
        animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(CleanUi.D_PANEL).setInterpolator(CleanUi.EASE)
                .withEndAction(null).start();
        refresh();
    }

    void close() {
        animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(CleanUi.D_PANEL).setInterpolator(CleanUi.EASE)
                .withEndAction(() -> setVisibility(INVISIBLE)).start();
    }

    /** Состояние с телевизора; капсула узнаёт его отсюда же. */
    void refresh() {
        joint.read(s -> {
            st = s;
            if (s != null) cat = catOf(s);
            buildAll();
            showPage(page, 0, false);
            owner.panelState(inputLabel(), ambLabel());
        });
    }

    String inputLabel() {
        return lastInput.isEmpty() ? s(R.string.clean_source) : lastInput;
    }

    String ambLabel() {
        if (st == null) return "Ambilight";
        if (!st.on) return s(R.string.clean_off);
        int c = catOf(st), i = styleIndex(c);
        return i >= 0 ? STY[c][i] : "Ambilight";
    }

    private static int catOf(CleanJoint.State s) {
        if ("FOLLOW_AUDIO".equals(s.style)) return 1;
        if ("FOLLOW_COLOR".equals(s.style) || "LOUNGE".equals(s.style)) return 2;
        return 0;
    }

    /** Выбранный стиль категории: что телевизор помнит в своём меню. */
    private int styleIndex(int c) {
        if (st == null) return -1;
        if (c == 0) {
            if (st.video >= 1 && st.video <= 5) return st.video - 1;
            for (int i = 0; i < VIDEO_SETTING.length; i++) if (VIDEO_SETTING[i].equals(st.menuSetting)) return i;
            return -1;
        }
        int[] items = c == 1 ? AUDIO_ITEM : LOUNGE_ITEM;
        int v = c == 1 ? st.audio : st.lounge;
        for (int i = 0; i < items.length; i++) if (items[i] == v) return i;
        return -1;
    }

    // ---- входы ----

    /** HDMI-порты по порядку (устройство по CEC — вместо своего порта: «PlayStation 5 · HDMI 1»), потом антенна. */
    private void loadInputs() {
        inputs.clear();
        TvInputManager tim = (TvInputManager) act.getSystemService(Activity.TV_INPUT_SERVICE);
        if (tim == null) return;
        List<TvInputInfo> all;
        try {
            all = new ArrayList<>(tim.getTvInputList());
        } catch (RuntimeException e) {
            return;
        }
        Map<String, TvInputInfo> byId = new HashMap<>();
        for (TvInputInfo i : all) byId.put(i.getId(), i);
        Map<String, List<TvInputInfo>> cec = new HashMap<>();
        for (TvInputInfo i : all) {
            if (i.getParentId() == null || !byId.containsKey(i.getParentId()) || i.isHidden(act)) continue;
            List<TvInputInfo> l = cec.get(i.getParentId());
            if (l == null) cec.put(i.getParentId(), l = new ArrayList<>());
            l.add(i);
        }
        List<TvInputInfo> ports = new ArrayList<>();
        String tuner = null;
        for (TvInputInfo i : all) {
            if (i.getType() == TvInputInfo.TYPE_HDMI && i.isPassthroughInput() && !i.isHidden(act)
                    && (i.getParentId() == null || !byId.containsKey(i.getParentId()))) ports.add(i);
            if (i.getType() == TvInputInfo.TYPE_TUNER && i.getId().matches(".*/HW\\d+$")
                    && (i.getServiceInfo().applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    && (tuner == null || i.getId().compareTo(tuner) < 0)) tuner = i.getId();
        }
        Collections.sort(ports, (a, b) -> label(a).compareToIgnoreCase(label(b)));
        for (TvInputInfo p : ports) {
            String port = label(p);
            List<TvInputInfo> devices = cec.get(p.getId());
            if (devices != null && !devices.isEmpty()) {
                for (TvInputInfo d : devices) {
                    CharSequence n = d.loadCustomLabel(act);
                    if (n == null || n.length() == 0) n = d.loadLabel(act);
                    String name = n == null ? port : n.toString().trim();
                    boolean ps = name.toLowerCase(Locale.ROOT).contains("ps5")
                            || name.toLowerCase(Locale.ROOT).contains("playstation");
                    if (ps) name = "PlayStation 5";
                    inputs.add(new Input(d.getId(), name, port, ps, false));
                }
            } else {
                CharSequence custom = p.loadCustomLabel(act);
                boolean named = custom != null && custom.length() > 0 && !custom.toString().equals(port);
                inputs.add(new Input(p.getId(), named ? custom.toString() : port, named ? port : "", false, false));
            }
        }
        if (tuner != null) inputs.add(new Input(tuner, s(R.string.clean_antenna), "", false, true));
    }

    private String label(TvInputInfo i) {
        CharSequence l = i.loadLabel(act);
        String s = l == null ? i.getId() : l.toString();
        return s.toUpperCase(Locale.ROOT).contains("HDMI") ? s : "HDMI " + s;
    }

    // ---- страницы ----

    private void buildAll() {
        buildRoot();
        buildInputs();
        buildAmb();
        buildWifi();
    }

    private FrameLayout clear(int p) {
        pages[p].removeAllViews();
        cells[p].clear();
        return pages[p];
    }

    private List<Cell> newRow(int p) {
        List<Cell> r = new ArrayList<>();
        cells[p].add(r);
        return r;
    }

    private void buildRoot() {
        FrameLayout pg = clear(ROOT);
        String guest = CleanSecrets.guestSsid(act);
        String[][] mods = {
                {s(R.string.clean_source), lastInput.isEmpty() ? s(R.string.clean_source_sub) : inputLabel()},
                {"Ambilight", st == null ? (joint.paired() ? s(R.string.clean_no_link) : s(R.string.clean_tv_menu))
                        : st.on ? ambLabel() : s(R.string.clean_amb_off_short)},
                {s(R.string.clean_sleep), st == null || st.sleep < 0 ? "—" : st.sleep == 0 ? s(R.string.clean_off)
                        : s(R.string.clean_minutes, st.sleep)},
                {s(R.string.clean_sound_only), s(R.string.clean_sound_only_sub)},
                {s(R.string.clean_guest_wifi), guest.isEmpty() ? s(R.string.clean_not_set) : guest},
                {s(R.string.clean_settings), s(R.string.clean_settings_sub)}};
        int[] icons = {inputIcon(), R.drawable.clean_ic_bulb, R.drawable.clean_ic_moon, R.drawable.clean_ic_screenoff,
                R.drawable.clean_ic_wifi, R.drawable.clean_ic_gear};
        boolean[] more = {true, true, false, false, true, false};
        float mw = (IN_W - PAD) / 2f, mh = 112;
        List<Cell> r = null;
        for (int i = 0; i < 6; i++) {
            if (i % 2 == 0) r = newRow(ROOT);
            FrameLayout m = new FrameLayout(act);
            Cell c = new Cell(m, CleanUi.SURFACE_2, R_ITEM, A_MOD, i);
            c.scale = true;
            m.addView(ui.icon(icons[i], CleanUi.T1), sized(26, 16, 16));
            if (more[i]) {
                ImageView chev = ui.icon(R.drawable.clean_ic_right, CleanUi.T3);
                m.addView(chev, sized(20, mw - 16 - 20, 16));
            }
            TextView t = ui.text(600, 20, CleanUi.T1, -0.01f);
            t.setText(mods[i][0]);
            ui.line(m, t, 16, mh - 16 - 52, 28, mw - 32);
            TextView s = ui.text(400, 18, CleanUi.T2, 0f);
            s.setText(mods[i][1]);
            s.setEllipsize(TextUtils.TruncateAt.END);
            ui.line(m, s, 16, mh - 16 - 24, 24, mw - 32);
            c.texts.add(t);
            ui.put(pg, m, PAD + (i % 2) * (mw + PAD), PAD + (i / 2) * (mh + PAD), mw, mh);
            m.setPivotX(mw * ui.k / 2);
            m.setPivotY(mh * ui.k / 2);
            r.add(c);
        }
        heights[ROOT] = ui.px(PAD + 3 * mh + 2 * PAD + PAD);
    }

    /** Значок последнего выбранного входа: PlayStation, антенна или HDMI (капсула CleanHome). */
    int inputIcon() {
        for (Input i : inputs) if (i.name.equals(lastInput)) return i.ps ? R.drawable.clean_ic_playstation : i.antenna ? R.drawable.clean_ic_ant : R.drawable.clean_ic_hdmi;
        return R.drawable.clean_ic_hdmi;
    }

    private void buildInputs() {
        FrameLayout pg = clear(INP);
        float y = PAD;
        y = plab(pg, s(R.string.clean_source), y);
        for (int i = 0; i < inputs.size(); i++) {
            Input in = inputs.get(i);
            FrameLayout r = new FrameLayout(act);
            Cell c = new Cell(r, 0, R_ITEM, A_INPUT, i);
            int icon = in.ps ? R.drawable.clean_ic_playstation : in.antenna ? R.drawable.clean_ic_ant : R.drawable.clean_ic_hdmi;
            r.addView(ui.icon(icon, CleanUi.T1), sized(22, 16, (ROW - 22) / 2f));
            TextView l = ui.text(400, 20, CleanUi.T1, -0.01f);
            l.setText(in.name);
            ui.line(r, l, 16 + 22 + 12, 0, ROW, IN_W - 50 - 120);
            if (!in.tag.isEmpty()) {
                TextView v = ui.text(400, 20, CleanUi.T2, -0.01f);
                v.setText(in.tag);
                v.setGravity(Gravity.END);
                ui.line(r, v, IN_W - 16 - 120 - (in.name.equals(lastInput) ? 32 : 0), 0, ROW, 120);
            }
            if (in.name.equals(lastInput)) r.addView(ui.icon(R.drawable.clean_ic_check, CleanUi.T1), sized(24, IN_W - 16 - 24, (ROW - 24) / 2f));
            ui.put(pg, r, PAD, y, IN_W, ROW);
            newRow(INP).add(c);
            y += ROW;
        }
        y += 16;
        y = plab(pg, s(R.string.clean_motion_title), y);
        int sel = -1;
        if (st != null) for (int i = 0; i < MOTION_ITEM.length; i++) if (MOTION_ITEM[i] == st.motion) sel = i;
        List<Cell> seg = segment(pg, y, new String[]{MOTION[0][0], MOTION[1][0], MOTION[2][0]}, sel, A_MOTION);
        boolean usable = st != null && st.motionAvailable;
        if (usable) cells[INP].add(seg);
        else for (Cell c : seg) c.view.setAlpha(0.32f);
        y += 52;
        TextView note = ui.text(400, 18, CleanUi.T2, 0f);
        note.setText(st == null ? (joint.paired() ? s(R.string.clean_no_link_tv) : s(R.string.clean_need_key))
                : !st.motionAvailable ? s(R.string.clean_motion_unavailable)
                : sel >= 0 ? MOTION[sel][1] : s(R.string.clean_motion_custom));
        note.setEllipsize(TextUtils.TruncateAt.END);
        ui.line(pg, note, PAD + 16, y + 8, 24, IN_W - 32);
        y += 32;
        heights[INP] = ui.px(y + PAD);
    }

    private void buildAmb() {
        FrameLayout pg = clear(AMB);
        boolean on = st != null && st.on;
        float y = PAD;
        // Строка «Ambilight» с переключателем
        FrameLayout pr = new FrameLayout(act);
        Cell power = new Cell(pr, CleanUi.SURFACE_2, R_ITEM, A_POWER, 0);
        TextView pl = ui.text(600, 20, CleanUi.T1, -0.01f);
        pl.setText("Ambilight");
        ui.line(pr, pl, 16, 0, ROW, -1);
        View track = new View(act);
        track.setBackground(ui.round(14, on ? CleanUi.GREEN : 0x2EFFFFFF));
        ui.put(pr, track, IN_W - 16 - 48, (ROW - 28) / 2f, 48, 28);
        View knob = new View(act);
        knob.setBackground(ui.round(10, Color.WHITE));
        ui.put(pr, knob, IN_W - 16 - 48 + (on ? 24 : 4), (ROW - 28) / 2f + 4, 20, 20);
        ui.put(pg, pr, PAD, y, IN_W, ROW);
        newRow(AMB).add(power);
        y += ROW + 16;

        FrameLayout rest = new FrameLayout(act);
        rest.setAlpha(on ? 1f : 0.32f);
        rest.setClipChildren(false);
        ui.put(pg, rest, PAD, y, IN_W, -1);
        float ry = 0;
        List<Cell> cats = segment(rest, ry, CATS, cat, A_CAT);
        ry += 52 + 8;
        int sel = styleIndex(cat);
        float cw = (IN_W - 8) / 2f, ch = 52;
        List<List<Cell>> styleRows = new ArrayList<>();
        for (int i = 0; i < STY[cat].length; i++) {
            FrameLayout s = new FrameLayout(act);
            Cell c = new Cell(s, CleanUi.SURFACE_2, R_ITEM, A_STY, i);
            c.on = i == sel;
            float lx = 16;
            int sw = SWATCH[cat] == null ? -1 : SWATCH[cat][i];
            if (sw != -1) {
                View dot = new View(act);
                GradientDrawable g = sw != 0 ? ui.round(8, sw) : rainbow();
                dot.setBackground(g);
                ui.put(s, dot, 16, (ch - 24) / 2, 24, 24);
                lx = 16 + 24 + 12;
            }
            TextView l = ui.text(400, 20, CleanUi.T1, -0.01f);
            l.setText(STY[cat][i]);
            l.setEllipsize(TextUtils.TruncateAt.END);
            ui.line(s, l, lx, 0, ch, cw - lx - 16 - (c.on ? 28 : 0));
            if (c.on) s.addView(ui.icon(R.drawable.clean_ic_check, CleanUi.T1), sized(24, cw - 16 - 24, (ch - 24) / 2));
            ui.put(rest, s, (i % 2) * (cw + 8), ry + (i / 2) * (ch + 8), cw, ch);
            if (i % 2 == 0) styleRows.add(new ArrayList<>());
            styleRows.get(styleRows.size() - 1).add(c);
        }
        int rowsN = styleRows.size();
        ry += rowsN * ch + (rowsN - 1) * 8 + 16;
        Cell bright = slider(rest, ry, s(R.string.clean_brightness), st == null ? 0 : Math.max(0, st.bright), 0, 10, A_BRIGHT);
        ry += ROW;
        Cell sat = slider(rest, ry, s(R.string.clean_saturation), st == null || st.sat == Integer.MIN_VALUE ? 0 : st.sat, -2, 2, A_SAT);
        ry += ROW;
        FrameLayout nr = new FrameLayout(act);
        Cell nat = new Cell(nr, 0, R_ITEM, A_NATIVE, 0);
        TextView nl = ui.text(400, 20, CleanUi.T1, -0.01f);
        nl.setText(R.string.clean_amb_all);
        ui.line(nr, nl, 16, 0, ROW, -1);
        nr.addView(ui.icon(R.drawable.clean_ic_right, CleanUi.T3), sized(20, IN_W - 16 - 20, (ROW - 20) / 2f));
        ui.put(rest, nr, 0, ry, IN_W, ROW);
        ry += ROW;
        if (on) {
            cells[AMB].add(cats);
            cells[AMB].addAll(styleRows);
            newRow(AMB).add(bright);
            newRow(AMB).add(sat);
            newRow(AMB).add(nat);
        }
        heights[AMB] = ui.px(y + ry + PAD);
    }

    private GradientDrawable rainbow() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFFF4A4A, 0xFFFFD24A, 0xFF4AFF7A, 0xFF4AB8FF, 0xFFB44AFF});
        g.setCornerRadius(8 * ui.k);
        return g;
    }

    private Cell slider(FrameLayout parent, float y, String label, int value, int lo, int hi, int action) {
        FrameLayout r = new FrameLayout(act);
        Cell c = new Cell(r, 0, R_ITEM, action, 0);
        TextView l = ui.text(400, 20, CleanUi.T1, -0.01f);
        l.setText(label);
        ui.line(r, l, 16, 0, ROW, -1);
        float bx = IN_W - 16 - 28 - 8 - 136, by = (ROW - 6) / 2f;
        View bar = new View(act);
        bar.setBackground(ui.round(3, 0x29FFFFFF));
        ui.put(r, bar, bx, by, 136, 6);
        float p = (value - lo) / (float) (hi - lo);
        View fill = new View(act);
        fill.setBackground(ui.round(3, CleanUi.T1));
        ui.put(r, fill, bx, by, Math.max(6, 136 * p), 6);
        View knob = new View(act);
        knob.setBackground(ui.round(9, Color.WHITE));
        knob.setElevation(ui.px(2));
        knob.setAlpha(0f);
        ui.put(r, knob, bx + 136 * p - 9, by - 6, 18, 18);
        c.onlyFocused.add(knob);
        TextView num = ui.text(400, 20, CleanUi.T2, 0f);
        num.setText(value > 0 && action == A_SAT ? "+" + value : String.valueOf(value).replace('-', '\u2212'));
        num.setGravity(Gravity.END);
        num.setFontFeatureSettings("tnum");
        ui.line(r, num, IN_W - 16 - 28, 0, ROW, 28);
        c.texts.add(num);
        c.textRest = CleanUi.T2;
        ui.put(parent, r, 0, y, IN_W, ROW);
        return c;
    }

    /** Сегменты: подложка 20, отступ 4, сегмент 16. */
    private List<Cell> segment(FrameLayout parent, float y, String[] labels, int selected, int action) {
        FrameLayout box = new FrameLayout(act);
        box.setBackground(ui.round(R_ITEM, CleanUi.SURFACE_2));
        ui.put(parent, box, parent == pages[INP] ? PAD : 0, y, IN_W, 52);
        List<Cell> out = new ArrayList<>();
        float w = (IN_W - 8 - 4 * (labels.length - 1)) / (float) labels.length;
        for (int i = 0; i < labels.length; i++) {
            FrameLayout s = new FrameLayout(act);
            Cell c = new Cell(s, 0, R_ITEM - 4, action, i);
            c.on = i == selected;
            c.textRest = CleanUi.T2;
            TextView t = ui.text(500, 20, CleanUi.T2, -0.01f);
            t.setText(labels[i]);
            t.setGravity(Gravity.CENTER_HORIZONTAL);
            ui.line(s, t, 0, 0, 44, w);
            c.texts.add(t);
            ui.put(box, s, 4 + i * (w + 4), 4, w, 44);
            out.add(c);
        }
        return out;
    }

    private float plab(FrameLayout pg, String text, float y) {
        TextView t = ui.text(600, 14, CleanUi.T3, 0.06f);
        t.setText(text.toUpperCase(new Locale("ru")));
        ui.line(pg, t, PAD + 16, y + 8, 24, -1);
        return y + 40;
    }

    private void buildWifi() {
        FrameLayout pg = clear(WIFI);
        String ssid = CleanSecrets.guestSsid(act), pass = CleanSecrets.guestPass(act);
        float q = 160;
        FrameLayout card = new FrameLayout(act);
        card.setBackground(ui.round(R_ITEM, Color.WHITE));
        card.setClipToOutline(true);   // скругление 20 = 32 − 12, белая картинка кода его не закрывает
        ImageView code = new ImageView(act);
        code.setImageBitmap(qr(ssid, pass, ui.px(q)));
        code.setScaleType(ImageView.ScaleType.FIT_XY);
        card.addView(code, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        ui.put(pg, card, PAD, PAD, q, q);
        float x = PAD + q + 16, w = IN_W - q - 16;
        TextView h = ui.text(600, 18, CleanUi.T3, 0.06f);
        h.setText(R.string.clean_guest_wifi_title);
        ui.line(pg, h, x, PAD, 24, w);
        String[][] dl = {{s(R.string.clean_network), ssid.isEmpty() ? s(R.string.clean_network_unset) : ssid},
                {s(R.string.clean_password), pass.isEmpty() ? "—" : pass}};
        float y = PAD + q - (24 + 32 + 8 + 24 + 32);
        for (int i = 0; i < dl.length; i++) {
            TextView dt = ui.text(400, 18, CleanUi.T3, 0f);
            dt.setText(dl[i][0]);
            ui.line(pg, dt, x, y, 24, w);
            TextView dd = ui.text(500, 20, CleanUi.T1, -0.01f);
            dd.setText(dl[i][1]);
            dd.setEllipsize(TextUtils.TruncateAt.END);
            ui.line(pg, dd, x, y + 24, 32, w);
            y += 24 + 32 + 8;
        }
        heights[WIFI] = ui.px(PAD + q + PAD);
    }

    /** QR в формате WIFI:, белое поле вокруг кода — тихая зона самого кода. */
    private static Bitmap qr(String ssid, String pass, int size) {
        Bitmap bmp = Bitmap.createBitmap(Math.max(1, size), Math.max(1, size), Bitmap.Config.ARGB_8888);
        bmp.eraseColor(Color.WHITE);
        if (ssid.isEmpty()) return bmp;
        String text = "WIFI:T:" + (pass.isEmpty() ? "nopass" : "WPA") + ";S:" + esc(ssid) + ";P:" + esc(pass) + ";;";
        try {
            Map<EncodeHintType, Object> hints = new HashMap<>();
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 0);
            BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints);
            int n = m.getWidth(), quiet = 3, cell = Math.max(1, size / (n + 2 * quiet));
            int off = (size - cell * n) / 2;
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    if (!m.get(x, y)) continue;
                    for (int dy = 0; dy < cell; dy++) {
                        for (int dx = 0; dx < cell; dx++) bmp.setPixel(off + x * cell + dx, off + y * cell + dy, 0xFF111111);
                    }
                }
            }
        } catch (Exception ignored) {
            // пустая белая карточка
        }
        return bmp;
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"");
    }

    private FrameLayout.LayoutParams sized(float size, float x, float y) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ui.px(size), ui.px(size), Gravity.TOP | Gravity.START);
        lp.leftMargin = ui.px(x);
        lp.topMargin = ui.px(y);
        return lp;
    }

    // ---- показ страниц ----

    private void showPage(int p, int dir, boolean animate) {
        int old = page;
        page = p;
        for (int i = 0; i < pages.length; i++) {
            FrameLayout v = pages[i];
            v.animate().cancel();
            if (i == p) {
                v.setVisibility(VISIBLE);
                if (animate) {
                    v.setAlpha(0f);
                    v.setTranslationX(dir * ui.px(24));
                    v.animate().alpha(1f).translationX(0).setStartDelay(60).setDuration(CleanUi.D_PANEL)
                            .setInterpolator(CleanUi.EASE).start();
                } else {
                    v.setAlpha(1f);
                    v.setTranslationX(0);
                }
            } else if (i == old && animate) {
                v.animate().alpha(0f).translationX(-dir * ui.px(24)).setStartDelay(0).setDuration(CleanUi.D_OUT)
                        .setInterpolator(CleanUi.EASE).withEndAction(() -> v.setVisibility(INVISIBLE)).start();
            } else {
                v.setAlpha(0f);
                v.setVisibility(INVISIBLE);
            }
        }
        setHeight(heights[p], animate);
        paintFocus();
    }

    private void setHeight(int h, boolean animate) {
        ViewGroup.LayoutParams lp = getLayoutParams();
        if (lp == null) return;
        if (heightAnim != null) heightAnim.cancel();
        if (!animate || lp.height <= 0) {
            lp.height = h;
            requestLayout();
            return;
        }
        heightAnim = ValueAnimator.ofInt(lp.height, h);
        heightAnim.setDuration(CleanUi.D_PANEL);
        heightAnim.setInterpolator(CleanUi.EASE);
        heightAnim.addUpdateListener(a -> {
            lp.height = (int) a.getAnimatedValue();
            requestLayout();
        });
        heightAnim.start();
    }

    private void paintFocus() {
        List<List<Cell>> rows = cells[page];
        row = rows.isEmpty() ? 0 : Math.max(0, Math.min(row, rows.size() - 1));
        col = rows.isEmpty() ? 0 : Math.max(0, Math.min(col, rows.get(row).size() - 1));
        for (int r = 0; r < rows.size(); r++) {
            for (int c = 0; c < rows.get(r).size(); c++) rows.get(r).get(c).paint(r == row && c == col);
        }
    }

    // ---- клавиши ----

    /** Все клавиши, пока панель открыта. */
    void key(int code) {
        boolean back = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE;
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (back) {
            if (page == ROOT) owner.closePanel();
            else {
                int from = page;
                row = from == INP ? 0 : from == AMB ? 0 : 2;
                col = from == AMB ? 1 : 0;
                if (from == INP) col = 0;
                showPage(ROOT, -1, true);
            }
            return;
        }
        List<List<Cell>> rows = cells[page];
        if (rows.isEmpty()) {
            if (ok) showPage(ROOT, -1, true);
            return;
        }
        Cell cur = rows.get(row).get(col);
        int dx = code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 0;
        if (dx != 0 && (cur.act == A_BRIGHT || cur.act == A_SAT)) {
            nudge(cur.act, dx);
            return;
        }
        if (dx != 0) {
            col = Math.max(0, Math.min(col + dx, rows.get(row).size() - 1));
        } else if (code == KeyEvent.KEYCODE_DPAD_UP && row > 0) {
            row--;
            col = rows.get(row).get(0).act == A_CAT ? cat : Math.min(col, rows.get(row).size() - 1);
        } else if (code == KeyEvent.KEYCODE_DPAD_DOWN && row < rows.size() - 1) {
            boolean fromCat = cur.act == A_CAT;
            row++;
            if (rows.get(row).get(0).act == A_MOTION) col = Math.max(0, motionSel());
            else col = Math.min(fromCat ? Math.min(col, 1) : col, rows.get(row).size() - 1);
        } else if (ok) {
            activate(cur);
            return;
        }
        paintFocus();
    }

    private int motionSel() {
        if (st != null) for (int i = 0; i < MOTION_ITEM.length; i++) if (MOTION_ITEM[i] == st.motion) return i;
        return 1;
    }

    private int sleepIndex() {
        if (st == null || st.sleep < 0) return -1;
        for (int i = SLEEP_MIN.length - 1; i >= 0; i--) if (st.sleep >= SLEEP_MIN[i]) return i;
        return 0;
    }

    private void activate(Cell c) {
        switch (c.act) {
            case A_MOD:
                mod(c.arg);
                break;
            case A_INPUT: {
                Input in = inputs.get(c.arg);
                lastInput = in.name;
                act.getSharedPreferences(CleanSecrets.PREFS, Activity.MODE_PRIVATE).edit()
                        .putString("last_input", lastInput).apply();
                owner.panelState(inputLabel(), ambLabel());
                owner.closePanel();
                if (in.antenna) owner.openLiveTv();
                else owner.openInput(in.id);
                break;
            }
            case A_MOTION: {
                int item = MOTION_ITEM[c.arg];
                if (st != null) st.motion = item;
                rebuild(INP);
                joint.selectItem(CleanJoint.MOTION, item, okay -> {
                    owner.toast(okay ? s(R.string.clean_motion_set, MOTION[c.arg][0]) : s(R.string.clean_tv_no_answer));
                    if (!okay) refresh();
                });
                break;
            }
            case A_POWER: {
                boolean on = st == null || !st.on;
                if (st != null) st.on = on;
                rebuild(AMB);
                joint.power(on, okay -> after(okay, on ? s(R.string.clean_amb_on) : s(R.string.clean_amb_off)));
                break;
            }
            case A_CAT:
                cat = c.arg;
                rebuild(AMB);
                break;
            case A_STY: {
                int i = c.arg;
                if (st != null) {
                    st.on = true;
                    if (cat == 0) { st.video = i + 1; st.style = "FOLLOW_VIDEO"; st.menuSetting = VIDEO_SETTING[i]; }
                    else if (cat == 1) { st.audio = AUDIO_ITEM[i]; st.style = "FOLLOW_AUDIO"; }
                    else { st.lounge = LOUNGE_ITEM[i]; st.style = "FOLLOW_COLOR"; }
                }
                rebuild(AMB);
                CleanJoint.Done<Boolean> done = okay -> after(okay, "Ambilight: " + STY[cat][i]);
                if (cat == 0) joint.followVideo(VIDEO_SETTING[i], done);
                else joint.selectItem(cat == 1 ? CleanJoint.FOLLOW_AUDIO : CleanJoint.LOUNGE,
                        cat == 1 ? AUDIO_ITEM[i] : LOUNGE_ITEM[i], done);
                break;
            }
            case A_NATIVE:
                owner.closePanel();
                start(new Intent("org.droidtv.action.AMBILIGHT_OSD"));
                break;
            default:
                break;
        }
    }

    private void after(boolean okay, String message) {
        owner.toast(okay ? message : s(R.string.clean_tv_no_answer));
        refresh();
    }

    private void mod(int i) {
        switch (i) {
            case 0:
                row = 0;
                for (int k = 0; k < inputs.size(); k++) if (inputs.get(k).name.equals(lastInput)) row = k;
                col = 0;
                if (!cells[INP].isEmpty() && cells[INP].get(row).get(0).act == A_MOTION) col = Math.max(0, motionSel());
                showPage(INP, 1, true);
                break;
            case 1:
                if (st == null) {
                    // Без JointSpace — родное меню кнопки Ambilight.
                    owner.closePanel();
                    start(new Intent("org.droidtv.action.AMBILIGHT_OSD"));
                } else {
                    row = 0;
                    col = 0;
                    showPage(AMB, 1, true);
                }
                break;
            case 2: {
                if (st == null) {
                    owner.toast(joint.paired() ? s(R.string.clean_tv_silent) : s(R.string.clean_need_key));
                    break;
                }
                int next = SLEEP_MIN[(Math.max(0, sleepIndex()) + 1) % SLEEP_MIN.length];
                st.sleep = next;
                rebuild(ROOT);
                joint.slider(CleanJoint.SLEEP, next,
                        okay -> after(okay, next == 0 ? s(R.string.clean_sleep_off) : s(R.string.clean_sleep_in, next)));
                break;
            }
            case 3:
                owner.closePanel();
                owner.soundOnly();
                break;
            case 4:
                if (CleanSecrets.guestSsid(act).isEmpty()) owner.toast(s(R.string.clean_guest_unset));
                else showPage(WIFI, 1, true);
                break;
            default:
                owner.closePanel();
                start(new Intent(android.provider.Settings.ACTION_SETTINGS));
                break;
        }
    }

    /** Ползунок: значение сразу на экране, на телевизор — через 300 мс после последнего нажатия. */
    private void nudge(int action, int d) {
        if (st == null) return;
        if (action == A_BRIGHT) st.bright = Math.max(0, Math.min(10, Math.max(0, st.bright) + d));
        else st.sat = Math.max(-2, Math.min(2, (st.sat == Integer.MIN_VALUE ? 0 : st.sat) + d));
        rebuild(AMB);
        removeCallbacks(sendSliders);
        postDelayed(sendSliders, 300);
    }

    private final Runnable sendSliders = this::sendSliders;

    private void sendSliders() {
        if (st == null) return;
        int b = st.bright, sat = st.sat;
        joint.slider(CleanJoint.BRIGHT, b, ok1 ->
                joint.slider(CleanJoint.SAT, sat, ok2 -> {
                    if (!(ok1 && ok2)) after(false, "");
                }));
    }

    /** Перестроить страницу, сохранив фокус. */
    private void rebuild(int p) {
        int r = row, c = col;
        if (p == ROOT) buildRoot();
        else if (p == INP) buildInputs();
        else if (p == AMB) buildAmb();
        row = r;
        col = c;
        if (p == page) {
            pages[p].setAlpha(1f);
            pages[p].setVisibility(VISIBLE);
            setHeight(heights[p], true);
            paintFocus();
        }
        owner.panelState(inputLabel(), ambLabel());
    }

    private void start(Intent i) {
        try {
            act.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            owner.toast(s(R.string.clean_not_on_this_tv));
        }
    }

    private String s(int id, Object... args) {
        return act.getString(id, args);
    }
}
