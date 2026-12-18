package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;

import java.util.HashMap;
import java.util.Map;

/** Inter для чистого главного экрана: один переменный шрифт (assets/fonts/Inter.ttf, OFL), начертание — осью wght. */
final class CleanType {
    private static final Map<Integer, Typeface> CACHE = new HashMap<>();

    private CleanType() {}

    /** Inter нужной жирности (100–900); оптический размер 14, как у веб-шрифта в прототипе. */
    static Typeface inter(Context ctx, int weight) {
        synchronized (CACHE) {
            Typeface t = CACHE.get(weight);
            if (t != null) return t;
            try {
                t = new Typeface.Builder(ctx.getAssets(), "fonts/Inter.ttf")
                        .setFontVariationSettings("'wght' " + weight + ", 'opsz' 14")
                        .setWeight(weight)
                        .build();
            } catch (RuntimeException e) {
                t = null;
            }
            if (t == null) t = Typeface.create(Typeface.SANS_SERIF, weight >= 600 ? Typeface.BOLD : Typeface.NORMAL);
            CACHE.put(weight, t);
            return t;
        }
    }

    /** Часть строки другой жирностью (температура в строке погоды). TypefaceSpan(Typeface) есть только с API 28. */
    static final class WeightSpan extends MetricAffectingSpan {
        private final Typeface face;

        WeightSpan(Typeface face) {
            this.face = face;
        }

        @Override
        public void updateDrawState(TextPaint p) {
            apply(p);
        }

        @Override
        public void updateMeasureState(TextPaint p) {
            apply(p);
        }

        private void apply(Paint p) {
            p.setTypeface(face);
        }
    }
}
