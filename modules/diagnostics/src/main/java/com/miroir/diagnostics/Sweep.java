package com.miroir.diagnostics;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

/**
 * A bar sweeping across once a second in a colour that cycles, and a count of the frames drawn:
 * no two frames alike, so a stream of it shows every stall or jump.
 */
public final class Sweep extends View {
    private final Paint bar = new Paint(), text = new Paint();
    private final long start = SystemClock.uptimeMillis();
    // Reused each frame: a pause to collect garbage would show as the very stutter this looks for
    private final float[] hsv = {0, 1, 1};
    private long frames;

    public Sweep(Context c) {
        super(c);
        text.setColor(Color.WHITE);
        text.setAntiAlias(true);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        long t = SystemClock.uptimeMillis() - start;
        canvas.drawColor(Color.rgb(20, 30, 60));
        float x = (t % 1000) / 1000f * w;
        hsv[0] = (t / 10f) % 360;
        bar.setColor(Color.HSVToColor(hsv));
        canvas.drawRect(x - w / 10f, 0, x + w / 10f, h, bar);
        text.setTextSize(Math.min(w, h) / 8f);
        canvas.drawText(String.valueOf(++frames), w / 20f, h / 2f, text);
        postInvalidateOnAnimation();
    }
}
