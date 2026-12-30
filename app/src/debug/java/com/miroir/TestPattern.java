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
 */
public final class TestPattern extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(new com.miroir.diagnostics.Sweep(this));
    }
}
