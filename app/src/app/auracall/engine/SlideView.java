package app.auracall.engine;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * A glossy black pill with a green handle. The handle stretches with the
 * finger. At the end the green fills the pill, the arrow turns into an icon and
 * a small bubble appears. Letting go early springs it back.
 */
final class SlideView extends View {
    interface Listener {
        void onSlide();
    }

    private static final float REST = 0.36f;
    private static final float ENOUGH = 0.72f;
    private static final long FILL = 170;
    private static final long SPRING = 420;
    /** One round of the resting animation: the arrow runs twice, then the handle stretches and a shine passes. */
    private static final long LOOP = 4600;
    /** The arrow, as columns and rows of dots, from the tail to the tip. */
    private static final float[][] ARROW = {{0, 2}, {1, 2}, {2, 2}, {3, 2}, {4, 2}, {2, 0}, {3, 1}, {3, 3}, {2, 4}};

    private final String label;
    private final String done;
    private final boolean phone;
    private final Listener listener;
    private final float dp;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shine = new Matrix();
    private final RectF box = new RectF();
    private final Path path = new Path();
    private final boolean moves = Look.moves();
    private final long born = SystemClock.uptimeMillis();

    private float pulled;
    private float from;
    private long letGo;
    private long filled;
    private float grab = -1;

    /** @param phone true for a phone icon at the end, false for a tick */
    SlideView(Context context, String label, String done, boolean phone, Listener listener) {
        super(context);
        this.label = label;
        this.done = done;
        this.phone = phone;
        this.listener = listener;
        dp = Look.dp(context, 1);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextAlign(Paint.Align.LEFT);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        setContentDescription(label);
        setClickable(true);
        setFocusable(true);
    }

    @Override
    protected void onMeasure(int width, int height) {
        // The space above the pill is for the bubble.
        setMeasuredDimension(MeasureSpec.getSize(width), Math.round(148 * dp));
    }

    // ---- Touch ----

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (filled > 0) return true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (event.getY() < pillTop()) return false;
                grab = event.getX();
                letGo = 0;
                pulled = 0;
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_MOVE:
                if (grab < 0) break;
                pulled = clamp((event.getX() - grab) / (inside() * (1 - REST)));
                break;
            case MotionEvent.ACTION_UP:
                if (grab >= 0 && pulled >= ENOUGH) complete();
                else release();
                break;
            case MotionEvent.ACTION_CANCEL:
                release();
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    private void release() {
        grab = -1;
        from = pulled;
        letGo = SystemClock.uptimeMillis();
    }

    private void complete() {
        if (filled > 0) return;
        from = pulled;
        filled = SystemClock.uptimeMillis();
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
        listener.onSlide();
    }

    /** A screen reader, a keyboard or a switch answers with a click. A plain tap does nothing. */
    @Override
    public boolean performClick() {
        super.performClick();
        complete();
        return true;
    }

    // ---- Drawing ----

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        boolean busy = drawAt(canvas, now - born, now);
        if (busy || moves) postInvalidateOnAnimation();
    }

    /** Draws one moment. Returns true while a movement that the user started is under way. */
    private boolean drawAt(Canvas canvas, long resting, long now) {
        float share = pulled;
        boolean busy = grab >= 0;
        if (filled > 0) {
            float t = moves ? clamp((now - filled) / (float) FILL) : 1;
            share = from + (1 - from) * (1 - (1 - t) * (1 - t));
            busy = now - filled < 2500;
        } else if (letGo > 0) {
            float t = moves ? clamp((now - letGo) / (float) SPRING) : 1;
            share = from * (float) (Math.exp(-5 * t) * Math.cos(9 * t)) * (1 - t);
            pulled = Math.max(0, share);
            busy = t < 1;
            if (!busy) letGo = 0;
        }
        boolean idle = moves && grab < 0 && filled == 0 && letGo == 0;
        float loop = idle ? (resting % LOOP) / 1000f : 0;
        // The handle leans with the arrow, and once in a while stretches a little.
        float stretch = idle ? 0.10f * bump(loop, 2.7f, 3.0f, 3.7f, 4.1f) : 0;

        drawPill(canvas);
        float pad = 9 * dp;
        float top = pillTop() + pad;
        float bottom = getHeight() - pad - dp;
        float left = pad + dp;
        float width = inside() * Math.min(1, Math.max(0.3f, REST + stretch + (1 - REST) * share));
        drawLabel(canvas, left + inside() * (REST + stretch * 0.5f), share, idle ? (loop - 2.9f) / 0.8f : -1);
        box.set(left, top, left + width, bottom);
        fill.setShader(new LinearGradient(left, top, left + width, bottom, Look.GREEN, Look.LIME, Shader.TileMode.CLAMP));
        fill.setAlpha(255);
        canvas.drawRoundRect(box, box.height() / 2, box.height() / 2, fill);
        fill.setShader(null);

        float change = clamp((share - 0.62f) / 0.3f);
        float centerX = box.centerX();
        float centerY = box.centerY();
        if (change < 1) drawArrow(canvas, centerX, centerY, idle ? loop : -1, 1 - change);
        if (change > 0) drawIcon(canvas, centerX, centerY, change, filled > 0 && moves ? (now - filled - FILL) / 1000f : -1);
        if (filled > 0) drawBubble(canvas, moves ? (now - filled - FILL) / 1000f : 0.5f);
        return busy;
    }

    private void drawPill(Canvas canvas) {
        float top = pillTop();
        float radius = (getHeight() - top) / 2;
        box.set(dp, top, getWidth() - dp, getHeight() - dp);
        fill.setShader(new LinearGradient(0, top, 0, getHeight(), 0xff1b1b1b, 0xff060606, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(box, radius, radius, fill);
        fill.setShader(null);
        // The light edge along the top fades out down the sides.
        line.setStrokeWidth(1.6f * dp);
        line.setShader(new LinearGradient(0, top, 0, top + radius, 0xe6ffffff, 0x14ffffff, Shader.TileMode.CLAMP));
        box.inset(1.6f * dp, 1.6f * dp);
        canvas.drawRoundRect(box, radius, radius, line);
        line.setShader(null);
    }

    private void drawLabel(Canvas canvas, float from, float share, float light) {
        float room = getWidth() - 14 * dp - from;
        text.setTextSize(20 * dp);
        while (text.measureText(label) > room - 12 * dp && text.getTextSize() > 12 * dp) text.setTextSize(text.getTextSize() - dp);
        float width = text.measureText(label);
        float x = from + (room - width) / 2 + 4 * dp;
        float y = (pillTop() + getHeight()) / 2 - (text.ascent() + text.descent()) / 2;
        int base = 0xffb4b4b4;
        if (light > 0 && light < 1) {
            LinearGradient band = new LinearGradient(-40 * dp, 0, 40 * dp, 0, new int[] {base, 0xffffffff, base}, null,
                    Shader.TileMode.CLAMP);
            shine.setTranslate(x - 40 * dp + (width + 80 * dp) * light, 0);
            band.setLocalMatrix(shine);
            text.setShader(band);
        }
        text.setColor(base);
        text.setAlpha(Math.round(255 * clamp(1 - share * 1.6f)));
        canvas.drawText(label, x, y, text);
        text.setShader(null);
    }

    /** @param loop seconds into the resting animation, or -1 to hold still */
    private void drawArrow(Canvas canvas, float x, float y, float loop, float strength) {
        float gap = 5.2f * dp;
        float shift = 0;
        float leave = 0;
        float build = 1;
        if (loop >= 0 && loop < 2.4f) {
            float t = loop % 1.2f;
            if (t < 0.3f) {
                shift = -1.6f * ease(t / 0.3f);
            } else if (t < 0.55f) {
                shift = -1.6f + 4.6f * ease((t - 0.3f) / 0.25f);
                leave = clamp((t - 0.42f) / 0.13f);
            } else if (t < 0.95f) {
                build = (t - 0.55f) / 0.4f;
            }
        }
        fill.setColor(Look.INK);
        for (float[] dot : ARROW) {
            float seen = strength;
            // It leaves tail first, and comes back dot by dot from the left.
            if (leave > 0) seen *= clamp(1 - (leave * 6 - dot[0]));
            if (build < 1) seen *= clamp(build * 6 - dot[0]);
            if (seen <= 0) continue;
            fill.setAlpha(Math.round(255 * seen));
            canvas.drawCircle(x + (dot[0] - 2 + shift) * gap, y + (dot[1] - 2) * gap, 1.9f * dp, fill);
        }
        fill.setAlpha(255);
    }

    /** @param t seconds since the green filled the pill, or a negative number before that */
    private void drawIcon(Canvas canvas, float x, float y, float strength, float t) {
        float wiggle = t > 0 && t < 0.9f ? (float) (Math.sin(t * 28) * 14 * (1 - t / 0.9f)) : 0;
        canvas.save();
        canvas.translate(x, y);
        canvas.rotate(wiggle);
        float size = (0.8f + 0.2f * strength) * 1.25f * dp;
        canvas.scale(size, size);
        line.setColor(Look.INK);
        line.setAlpha(Math.round(255 * strength));
        line.setStrokeWidth(2);
        path.reset();
        if (phone) {
            handset(path);
            canvas.drawPath(path, line);
            box.set(-6, -10, 10, 6);
            canvas.drawArc(box, -80, 70, false, line);
            box.set(-2, -6, 6, 2);
            canvas.drawArc(box, -80, 70, false, line);
        } else {
            path.moveTo(-8, 0);
            path.lineTo(-2.5f, 6);
            path.lineTo(8.5f, -6);
            canvas.drawPath(path, line);
        }
        canvas.restore();
        line.setAlpha(255);
    }

    /** An outlined handset in a box from -12 to 12. */
    static void handset(Path path) {
        path.moveTo(-9, -9.5f);
        path.lineTo(-5.2f, -9.5f);
        path.quadTo(-4.2f, -9.5f, -3.9f, -8.5f);
        path.lineTo(-2.9f, -5.2f);
        path.quadTo(-2.6f, -4.2f, -3.4f, -3.5f);
        path.lineTo(-5.2f, -2);
        path.quadTo(-2.9f, 2.9f, 2, 5.2f);
        path.lineTo(3.5f, 3.4f);
        path.quadTo(4.2f, 2.6f, 5.2f, 2.9f);
        path.lineTo(8.5f, 3.9f);
        path.quadTo(9.5f, 4.2f, 9.5f, 5.2f);
        path.lineTo(9.5f, 9);
        path.quadTo(9.5f, 10.6f, 7.9f, 10.5f);
        path.cubicTo(-2.6f, 9.8f, -9.8f, 2.6f, -10.5f, -7.9f);
        path.quadTo(-10.6f, -9.5f, -9, -9.5f);
        path.close();
    }

    private void drawBubble(Canvas canvas, float t) {
        float seen = clamp(t / 0.18f) * clamp((2.1f - t) / 0.3f);
        if (seen <= 0) return;
        text.setTextSize(14 * dp);
        text.setColor(0xff1d3a10);
        text.setAlpha(Math.round(255 * seen));
        float half = text.measureText(done) / 2 + 14 * dp;
        float x = getWidth() / 2f;
        float bottom = pillTop() - 14 * dp + 8 * dp * (1 - clamp(t / 0.18f));
        fill.setColor(Look.BUBBLE);
        fill.setAlpha(Math.round(255 * seen));
        box.set(x - half, bottom - 32 * dp, x + half, bottom);
        canvas.drawRoundRect(box, 12 * dp, 12 * dp, fill);
        path.reset();
        path.moveTo(x - 6 * dp, bottom - dp);
        path.lineTo(x, bottom + 6 * dp);
        path.lineTo(x + 6 * dp, bottom - dp);
        path.close();
        canvas.drawPath(path, fill);
        canvas.drawText(done, x - half + 14 * dp, box.centerY() - (text.ascent() + text.descent()) / 2, text);
        fill.setAlpha(255);
    }

    private float pillTop() {
        return getHeight() - 92 * dp;
    }

    private float inside() {
        return getWidth() - 20 * dp;
    }

    private static float clamp(float value) {
        return Math.max(0, Math.min(1, value));
    }

    private static float ease(float t) {
        return t * t * (3 - 2 * t);
    }

    /** Rises from a to b, stays, and falls from c to d. */
    private static float bump(float t, float a, float b, float c, float d) {
        return ease(clamp((t - a) / (b - a))) * ease(clamp((d - t) / (d - c)));
    }
}
