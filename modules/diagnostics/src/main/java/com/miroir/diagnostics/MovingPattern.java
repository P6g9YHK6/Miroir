package com.miroir.diagnostics;

import android.app.Activity;
import android.os.Bundle;
import android.view.WindowManager;

/**
 * The smoothness test: the moving pattern over the whole screen, kept on; Back ends it. The app
 * names it for screen readers (EXTRA_LABEL), its words being the app's.
 */
public final class MovingPattern extends Activity {
    public static final String EXTRA_LABEL = "label";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Sweep sweep = new Sweep(this);
        sweep.setContentDescription(getIntent().getStringExtra(EXTRA_LABEL));
        setContentView(sweep);
    }
}
