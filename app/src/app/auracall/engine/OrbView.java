package app.auracall.engine;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

/** A round field of dots that shows whether the call rings, listens, thinks or speaks. */
final class OrbView extends View {
    enum Mood { RINGING, LISTENING, THINKING, SPEAKING, STILL }

    private static final int ROWS = 19;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean moves = Look.moves();
    private Mood mood = Mood.STILL;

    OrbView(Context context) {
        super(context);
    }

    void show(Mood next) {
        mood = next;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float t = moves ? (SystemClock.uptimeMillis() % 600000) / 1000f : 0.4f;
        float gap = Math.min(getWidth(), getHeight()) / (float) ROWS;
        float middle = (ROWS - 1) / 2f;
        for (int row = 0; row < ROWS; row++) {
            for (int column = 0; column < ROWS; column++) {
                float x = column - middle;
                float y = row - middle;
                float far = (float) Math.sqrt(x * x + y * y) / middle;
                if (far > 1.02f) continue;
                float light = light(x / middle, y / middle, far, t);
                paint.setColor(mix(light, (x / middle + 1) / 2));
                canvas.drawCircle(getWidth() / 2f + x * gap, getHeight() / 2f + y * gap, gap * (0.17f + 0.2f * light), paint);
            }
        }
        if (moves && mood != Mood.STILL) postInvalidateOnAnimation();
    }

    /** How bright one dot is, from 0 to 1. */
    private float light(float x, float y, float far, float t) {
        double value;
        switch (mood) {
            case RINGING: // Rings run outward.
                value = Math.pow(Math.max(0, Math.sin((far * 1.6 - t * 1.3) * 2 * Math.PI)), 2) * (1.1 - far * 0.6);
                break;
            case LISTENING: // A calm circle that breathes.
                value = far < 0.45 + 0.12 * Math.sin(t * 2.4) ? 0.9 : 0.05;
                break;
            case THINKING: // A beam that turns.
                double angle = (Math.atan2(y, x) - t * 3.2) / (2 * Math.PI);
                value = Math.pow(angle - Math.floor(angle), 3) * (far > 0.35 ? 1 : 0.2);
                break;
            case SPEAKING: // A sound wave from side to side.
                double height = (0.25 + 0.5 * Math.abs(Math.sin(t * 5.1 + x * 4) * Math.sin(t * 3.3 - x * 7))) * (1 - x * x);
                value = Math.abs(y) < height ? 1 - Math.abs(y) * 0.5 : 0.05;
                break;
            default:
                value = far < 0.45 ? 0.45 : 0.05;
        }
        return (float) Math.max(0.05, Math.min(1, value));
    }

    private static int mix(float light, float right) {
        int red = Math.round(0x6b + (0xaa - 0x6b) * right);
        int blue = Math.round(0x4f + (0x1e - 0x4f) * right);
        return Math.round(40 + 215 * light) << 24 | red << 16 | 0xff << 8 | blue;
    }
}
