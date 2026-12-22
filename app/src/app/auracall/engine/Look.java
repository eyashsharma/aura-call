package app.auracall.engine;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ReplacementSpan;
import app.auracall.Shell;
import java.io.File;

/** Colors, the dot font and sizes that the native screens share. */
final class Look {
    static final int BLACK = 0xff000000;
    static final int WHITE = 0xffffffff;
    static final int SOFT = 0xffa3a3a3;
    static final int GREEN = 0xff6bff4f;
    static final int LIME = 0xffaaff1e;
    static final int INK = 0xff0a0f04;
    static final int BUBBLE = 0xffd6ffc4;
    private static Typeface dots;

    private Look() {}

    /** The dot-matrix font. Letters and emoji that it lacks come from the phone's own fonts. */
    static Typeface dots() {
        if (dots != null) return dots;
        try {
            dots = new Typeface.Builder(new File(Shell.ui(), "doto.ttf"))
                    .setFontVariationSettings("'wght' 900, 'ROND' 100").build();
        } catch (RuntimeException unreadable) {
            dots = null;
        }
        if (dots == null) dots = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        return dots;
    }

    /** A time in dot lettering, with a colon of two plain dots in place of the font's crosses. */
    static CharSequence clock(String time) {
        SpannableString text = new SpannableString(time);
        for (int i = time.indexOf(':'); i >= 0; i = time.indexOf(':', i + 1)) {
            text.setSpan(new Colon(), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }

    private static final class Colon extends ReplacementSpan {
        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt metrics) {
            return Math.round(paint.getTextSize() * 0.36f);
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            float size = paint.getTextSize();
            float middle = x + size * 0.18f;
            canvas.drawCircle(middle, y - size * 0.16f, size * 0.055f, paint);
            canvas.drawCircle(middle, y - size * 0.46f, size * 0.055f, paint);
        }
    }

    static float dp(Context context, float size) {
        return size * context.getResources().getDisplayMetrics().density;
    }

    /** False when the user turned animations off. */
    static boolean moves() {
        return ValueAnimator.areAnimatorsEnabled();
    }
}
