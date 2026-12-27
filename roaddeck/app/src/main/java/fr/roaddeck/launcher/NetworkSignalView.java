package fr.roaddeck.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/** Paints the existing top mask. The mask retains its reveal action and touch bounds. */
final class NetworkSignalView extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float scale;
    private LinearGradient tint;
    private NetworkSignal sample = NetworkSignal.unavailable();

    NetworkSignalView(Context context) {
        super(context);
        scale = getResources().getDisplayMetrics().density;
        ink.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ink.setStrokeCap(Paint.Cap.ROUND);
    }

    NetworkSignal sample() { return sample; }

    void show(NetworkSignal next) {
        if (sample.level == next.level && sample.label.equals(next.label)) return;
        sample = next;
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (width > 0) tint = new LinearGradient(0, 0, width, 0,
                new int[]{0xffbb86ff, 0xff869fff, 0xff5fe2d4}, null, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (h < 2 || w < 32 * scale) return;
        float unit = Math.min(scale, h / 18f);
        float x = 8 * unit, y = h - 3 * unit;
        float end = w - x;
        boolean measured = sample.level >= 0;
        boolean warn = "offline".equals(sample.type) || (measured && sample.level <= 25);
        int accent = warn ? 0xffefac82 : measured ? 0xff9fc7f6 : 0xff929ebe;

        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(Math.max(1f, 2.4f * unit));
        ink.setColor(0xff343b55);
        canvas.drawLine(x, y, end, y, ink);
        if (sample.level > 0) {
            ink.setColor(accent);
            if (!warn) ink.setShader(tint);
            float filled = x + (end - x) * sample.level / 100f;
            canvas.drawLine(x, y, filled, y, ink);
            ink.setShader(null);
            ink.setStyle(Paint.Style.FILL);
            ink.setColor(warn ? 0xffffc496 : 0xffc7e4ff);
            canvas.drawCircle(filled, y, 2f * unit, ink);
        }
        if (h < 15 * scale || w < 112 * scale) return;
        float center = (h - 5f * unit) * .5f;
        float size = Math.min(12f * scale, (h - 6f * unit) * .67f);
        ink.setTextSize(size);
        float max = Math.min(w - 40 * scale, 238 * scale);
        float width = ink.measureText(sample.label);
        if (width > max) {
            size *= max / width;
            ink.setTextSize(size);
            width = ink.measureText(sample.label);
        }
        float start = (w - width - 1.65f * size) / 2f;
        icon(canvas, start + size * .55f, center, size, accent);
        ink.setStyle(Paint.Style.FILL);
        ink.setColor(warn ? 0xfff0be9b : 0xffc4cce1);
        canvas.drawText(sample.label, start + 1.65f * size,
                center - .5f * (ink.ascent() + ink.descent()), ink);
    }

    private void icon(Canvas canvas, float x, float y, float s, int color) {
        ink.setColor(color);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(s * .12f);
        if ("wifi".equals(sample.type)) {
            y += s * .36f;
            for (float r = .38f * s; r < .83f * s; r += .34f * s) {
                canvas.drawArc(x - r, y - r, x + r, y + r, 224, 92, false, ink);
            }
            ink.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x, y, .115f * s, ink);
        } else if ("mobile".equals(sample.type) && sample.level >= 0) {
            ink.setStrokeWidth(s * .16f);
            for (int i = 0; i < 4; i++) {
                ink.setColor(i * 25 < sample.level ? color : 0xff515b78);
                float column = x + (i - 1.5f) * .265f * s;
                canvas.drawLine(column, y + s * .34f, column, y + s * (.26f - .21f * i), ink);
            }
        } else {
            canvas.drawCircle(x, y, s * .4f, ink);
            if ("offline".equals(sample.type)) {
                float d = s * .28f;
                canvas.drawLine(x - d, y + d, x + d, y - d, ink);
            }
        }
    }
}
