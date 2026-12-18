package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/** Общие размеры, цвета и помощники макета чистого экрана: всё в пикселях макета 1920, умножается на k. */
final class CleanUi {
    static final int T1 = 0xF5FFFFFF, T2 = 0x9EFFFFFF, T3 = 0x66FFFFFF;
    static final int SURFACE = 0xFF25252A, SURFACE_2 = 0xFF313137, SURFACE_3 = 0xFF3D3D44, FOCUS = 0xFF55555E;
    static final int LINE = 0x14FFFFFF, GREEN = 0xFF34C759;
    static final Interpolator EASE = new PathInterpolator(0.2f, 0.8f, 0.2f, 1f);
    static final int D_OUT = 120, D_FOCUS = 160, D_PANEL = 240, D_SCROLL = 420;

    final Context ctx;
    final float k;

    CleanUi(Context ctx) {
        this.ctx = ctx;
        this.k = ctx.getResources().getDisplayMetrics().widthPixels / 1920f;
    }

    int px(float design) {
        return Math.round(design * k);
    }

    /** Базовая линия одной строки CSS: верх строки, её высота и кегль (у Inter ascent .96875, descent .2421875). */
    static float base(float lineTop, float lineH, float fs) {
        return lineTop + lineH / 2f + 0.36328f * fs;
    }

    /** Отступ сверху (px экрана), при котором первая базовая линия встаёт на baseline макета. */
    int top(TextView t, float baseline) {
        Paint.FontMetricsInt fm = t.getPaint().getFontMetricsInt();
        return Math.round(baseline * k) + fm.ascent;
    }

    TextView text(int weight, float size, int color, float tracking) {
        TextView t = new TextView(ctx);
        t.setTypeface(CleanType.inter(ctx, weight));
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * k);
        t.setTextColor(color);
        t.setLetterSpacing(tracking);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        return t;
    }

    ImageView icon(int res, int color) {
        ImageView v = new ImageView(ctx);
        v.setImageResource(res);
        v.setColorFilter(color);
        return v;
    }

    GradientDrawable round(float radius, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(radius * k);
        d.setColor(color);
        return d;
    }

    /** Ребёнок FrameLayout в точке макета (x, y), размер w×h в пикселях макета (WRAP — меньше нуля). */
    void put(ViewGroup parent, View v, float x, float y, float w, float h) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                w < 0 ? ViewGroup.LayoutParams.WRAP_CONTENT : px(w),
                h < 0 ? ViewGroup.LayoutParams.WRAP_CONTENT : px(h), Gravity.TOP | Gravity.START);
        lp.leftMargin = px(x);
        lp.topMargin = px(y);
        parent.addView(v, lp);
    }

    /** Строка текста с базовой линией по макету (строка CSS: верх lineTop, высота lineH). */
    void line(ViewGroup parent, TextView t, float x, float lineTop, float lineH, float w) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                w < 0 ? ViewGroup.LayoutParams.WRAP_CONTENT : px(w), ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        lp.leftMargin = px(x);
        lp.topMargin = top(t, base(lineTop, lineH, t.getTextSize() / k));
        parent.addView(t, lp);
    }
}
