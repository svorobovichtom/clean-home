package com.gathin.tvhome;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Полоса под доком (.sec в прототипе): заголовок 20/24, через 16 — карточки в ряд с зазором 32.
 * Широкая карточка 256×144 с двумя строками подписи под ней (12 + 24 + 24), постер 160×240 без подписи.
 * В широкой полосе карточка с вертикальной обложкой (Program.tall) — постер 160×240 с той же подписью;
 * обложки стоят на одной нижней линии, подписи — в одну строку.
 * Фокус как у плиток дока: 1.06, белая обводка 2. Ряд сдвигается по целым карточкам так, чтобы после
 * фокуса была видна ещё одна (trackX в прототипе).
 */
@SuppressLint("ViewConstructor")
final class CleanTrack extends FrameLayout {
    static final int HEAD = 40, WIDE_W = 256, WIDE_H = 144, POSTER_W = 160, POSTER_H = 240, GAP = 32, R = 16;
    static final int CAPTION = 12 + 48;
    private static final int SPAN = 1920 - 2 * 112;   // ширина полосы между полями

    private final CleanUi ui;
    private final CleanArt art;
    private final FrameLayout track;
    private final List<Card> cards = new ArrayList<>();
    final CleanRows.Row row;
    /** Высота обложек полосы: самая высокая карточка. */
    private final int faceH;
    /** Левый край каждой карточки в полосе и правый край последней. */
    private final int[] xs;
    private final int total;
    /** Подпись под обложками: 12 + 48, а если есть узкий постер — ещё строка (подзаголовок в две). */
    private final int caption;
    private int focus = -1, shown = -1;

    CleanTrack(Context ctx, CleanUi ui, CleanArt art, CleanRows.Row row) {
        super(ctx);
        this.ui = ui;
        this.art = art;
        this.row = row;
        int n = row.items.size(), x = 0, h = 0;
        xs = new int[n];
        for (int i = 0; i < n; i++) {
            xs[i] = x;
            x += w(row.items.get(i)) + GAP;
            h = Math.max(h, hgt(row.items.get(i)));
        }
        total = Math.max(0, x - GAP);
        faceH = h;
        boolean narrow = false;
        for (CleanRows.Program p : row.items) narrow |= !row.poster && p.tall;
        caption = row.poster ? 0 : narrow ? CAPTION + 24 : CAPTION;
        setClipChildren(false);
        setClipToPadding(false);
        TextView head = ui.text(600, 20, CleanUi.T2, -0.01f);
        head.setText(row.title);
        head.setEllipsize(TextUtils.TruncateAt.END);
        ui.line(this, head, 0, 0, 24, SPAN);
        track = new FrameLayout(ctx);
        track.setClipChildren(false);
        track.setClipToPadding(false);
        ui.put(this, track, 0, HEAD, Math.max(total, 1), height() - HEAD);
        for (int i = 0; i < n; i++) {
            CleanRows.Program p = row.items.get(i);
            Card c = new Card(p, w(p), hgt(p));
            ui.put(track, c, xs[i], 0, w(p), faceH + caption);
            cards.add(c);
        }
    }

    private boolean tall(CleanRows.Program p) {
        return row.poster || p.tall;
    }

    private int w(CleanRows.Program p) {
        return tall(p) ? POSTER_W : WIDE_W;
    }

    private int hgt(CleanRows.Program p) {
        return tall(p) ? POSTER_H : WIDE_H;
    }

    /** Высота секции в пикселях макета (без зазора до следующей). */
    int height() {
        return HEAD + faceH + caption;
    }

    int size() {
        return cards.size();
    }

    /**
     * Сдвиг ряда влево (px макета), когда фокус на карточке index: правый край следующей карточки (или
     * последней) — в пределах полосы. Сдвиг — до начала карточки, чтобы слева не торчал обрезок.
     */
    private int shift(int index) {
        int n = xs.length;
        if (n == 0 || total <= SPAN) return 0;
        int next = Math.min(index + 1, n - 1);
        int need = Math.min(xs[next] + w(row.items.get(next)) - SPAN, total - SPAN);
        if (need <= 0) return 0;
        for (int k = 0; k < n; k++) if (xs[k] >= need) return Math.min(xs[k], xs[Math.max(0, index)]);
        return need;
    }

    /** Левый край карточки index на экране (от левого поля, px макета) при её же сдвиге ряда. */
    int screenX(int index) {
        return xs.length == 0 ? 0 : xs[index] - shift(index);
    }

    /** Карточка, которая окажется ближе всего к точке x на экране. */
    int nearest(int x) {
        int best = 0, bestD = Integer.MAX_VALUE;
        for (int i = 0; i < cards.size(); i++) {
            int d = Math.abs(screenX(i) - x);
            if (d < bestD) { best = i; bestD = d; }
        }
        return best;
    }

    /** focused: -1 — фокуса в полосе нет; scroll — по какой карточке выставлен сдвиг ряда. */
    void focus(int focused, int scroll, boolean animate) {
        if (focused == focus && scroll == shown && animate) return;
        focus = focused;
        shown = scroll;
        for (int i = 0; i < cards.size(); i++) cards.get(i).focus(i == focused, animate);
        float x = -ui.px(shift(Math.max(0, Math.min(scroll, xs.length - 1))));
        if (animate) track.animate().translationX(x).setDuration(CleanUi.D_SCROLL).setInterpolator(CleanUi.EASE).start();
        else {
            track.animate().cancel();
            track.setTranslationX(x);
        }
    }

    /** Карточка: обложка, без фокуса чуть темнее (12 %) с тонкой линией; прогресс и метка — в отступе 12. */
    private final class Card extends FrameLayout {
        private final FrameLayout face;
        private final View rest, ring;
        private boolean focused;

        private final int cardW, cardH;

        Card(CleanRows.Program p, int cardW, int cardH) {
            super(CleanTrack.this.getContext());
            this.cardW = cardW;
            this.cardH = cardH;
            setClipChildren(false);
            Context ctx = getContext();
            face = new FrameLayout(ctx);
            final float r = R * ui.k;
            face.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
                }
            });
            face.setClipToOutline(true);
            face.setBackgroundColor(0xFF1F1F25);
            ui.put(this, face, 0, faceH - cardH, cardW, cardH);   // обложки — на общей нижней линии

            // Пока обложки нет (или она не загрузилась) — название на плашке, как .pt в прототипе.
            TextView name = ui.text(700, 18, CleanUi.T1, 0.02f);
            name.setText(p.title.toUpperCase(new Locale("ru")));
            name.setSingleLine(false);
            name.setMaxLines(3);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setLineSpacing(ui.px(24) - name.getPaint().getFontMetricsInt(null), 1f);
            name.setShadowLayer(ui.px(12), 0, ui.px(2), 0x99000000);
            LayoutParams nlp = new LayoutParams(ui.px(cardW - 24), LayoutParams.WRAP_CONTENT,
                    android.view.Gravity.BOTTOM | android.view.Gravity.START);
            nlp.leftMargin = ui.px(12);
            nlp.bottomMargin = ui.px(12);
            face.addView(name, nlp);

            ImageView img = new ImageView(ctx);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            face.addView(img, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            art.into(img, p.art, ui.px(cardW), ui.px(cardH), b -> name.setVisibility(GONE));

            if (p.progress > 0) {
                FrameLayout bar = new FrameLayout(ctx);
                bar.setBackground(ui.round(2, 0x47FFFFFF));
                LayoutParams blp = new LayoutParams(LayoutParams.MATCH_PARENT, ui.px(4),
                        android.view.Gravity.BOTTOM);
                blp.leftMargin = blp.rightMargin = blp.bottomMargin = ui.px(12);
                face.addView(bar, blp);
                View fill = new View(ctx);
                fill.setBackground(ui.round(2, 0xFFFFFFFF));
                bar.addView(fill, new LayoutParams(Math.max(ui.px(4), Math.round(ui.px(cardW - 24) * p.progress)),
                        LayoutParams.MATCH_PARENT));
            }
            if (p.badge != null) {
                // Метка в отступе 12 → скругление 16 − 12 = 4.
                TextView badge = ui.text(600, 14, 0xFF111111, 0f);
                badge.setText(p.badge);
                badge.setBackground(ui.round(4, 0xFFFFFFFF));
                badge.setPadding(ui.px(8), 0, ui.px(8), 0);
                badge.setGravity(android.view.Gravity.CENTER_VERTICAL);
                ui.put(face, badge, 12, 12, -1, 24);   // строка 16 + отступы 4 сверху и снизу
            }

            rest = new View(ctx);
            GradientDrawable rd = ui.round(R, 0x1F000000);
            rd.setStroke(Math.max(1, ui.px(1)), 0x0FFFFFFF);
            rest.setBackground(rd);
            face.addView(rest, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            ring = new View(ctx);
            GradientDrawable fd = ui.round(R, 0);
            fd.setStroke(ui.px(2), 0xD9FFFFFF);
            ring.setBackground(fd);
            ring.setAlpha(0f);
            face.addView(ring, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            if (!row.poster) {
                TextView t = ui.text(500, 18, CleanUi.T1, 0f);
                t.setText(p.title);
                t.setEllipsize(TextUtils.TruncateAt.END);
                ui.line(this, t, 0, faceH + 12, 24, cardW);
                String sub = p.sub == null ? "" : p.sub;
                if (p.left != null) sub = sub.isEmpty() ? p.left : sub + " · " + p.left;
                if (!sub.isEmpty()) {
                    TextView s = ui.text(400, 18, CleanUi.T2, 0f);
                    s.setEllipsize(TextUtils.TruncateAt.END);
                    if (cardW < WIDE_W) {
                        // Узкий постер: «осталось N мин» — второй строкой, без висящей «·» в конце первой.
                        String one = p.sub == null ? "" : p.sub.replace(' ', '\u00A0');
                        s.setText(p.left == null ? one : one.isEmpty() ? p.left : one + "\n" + p.left);
                        s.setSingleLine(false);
                        s.setMaxLines(2);
                        s.setLineSpacing(ui.px(24) - s.getPaint().getFontMetricsInt(null), 1f);
                    } else {
                        s.setText(sub);
                    }
                    ui.line(this, s, 0, faceH + 12 + 24, 24, cardW);
                }
            }
        }

        void focus(boolean f, boolean animate) {
            if (f == focused && animate) return;
            focused = f;
            float s = f ? 1.06f : 1f, z = f ? ui.px(16) : 0f;
            face.setPivotX(ui.px(cardW) / 2f);
            face.setPivotY(ui.px(cardH) / 2f);
            face.animate().cancel();
            rest.animate().cancel();
            ring.animate().cancel();
            if (!animate) {
                face.setScaleX(s);
                face.setScaleY(s);
                face.setTranslationZ(z);
                rest.setAlpha(f ? 0f : 1f);
                ring.setAlpha(f ? 1f : 0f);
                return;
            }
            face.animate().scaleX(s).scaleY(s).translationZ(z).setDuration(CleanUi.D_FOCUS)
                    .setInterpolator(CleanUi.EASE).start();
            rest.animate().alpha(f ? 0f : 1f).setDuration(CleanUi.D_FOCUS).setInterpolator(CleanUi.EASE).start();
            ring.animate().alpha(f ? 1f : 0f).setDuration(CleanUi.D_FOCUS).setInterpolator(CleanUi.EASE).start();
        }
    }
}
