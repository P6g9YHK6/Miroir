package com.miroir;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;

/**
 * Debug builds only: a bar sweeping across at the display's rate and a frame count, so the stream
 * always has something new to send and the smoothness checks can tell a stall from a still screen.
 * adb shell am start -n com.miroir.debug/com.miroir.TestPattern; Back ends it.
 * With --ez detail true, a still checkerboard instead: fine detail everywhere, for the plugin test
 * to see where a pixelated area lands.
 */
public final class TestPattern extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(getIntent().getBooleanExtra("detail", false) ? new Checks(this) : new com.miroir.diagnostics.Sweep(this));
    }

    private static final class Checks extends View {
        private final Paint white = new Paint();

        Checks(Context c) {
            super(c);
            white.setColor(Color.WHITE);
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            float cell = Math.max(4, Math.min(w, h) / 32f);
            canvas.drawColor(Color.BLACK);
            for (int y = 0; y * cell < h; y++) {
                for (int x = y % 2; x * cell < w; x += 2) canvas.drawRect(x * cell, y * cell, (x + 1) * cell, (y + 1) * cell, white);
            }
            // The same again and again: a still screen would send no frames to the stream
            postInvalidateDelayed(100);
        }
    }
}
