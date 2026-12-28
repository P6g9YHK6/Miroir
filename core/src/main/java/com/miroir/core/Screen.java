package com.miroir.core;

import android.content.Context;
import android.content.Intent;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.view.Surface;

/** The phone's screen, mirrored into the surface the stream reads, with the permission the person gave. */
public interface Screen extends Module {
    /**
     * Starts with the answer to the system's capture question; {@code onStop} runs on {@code handler}
     * when the system ends it. Throws when it can't start.
     */
    Capture open(Context context, int resultCode, Intent answer, Runnable onStop, Handler handler) throws Exception;

    interface Capture {
        /** The permission itself, which also lets the sound of what plays be recorded. */
        MediaProjection projection();

        /** The screen drawn into {@code surface} at {@code w} by {@code h}; resized and moved through what it returns. */
        VirtualDisplay mirror(int w, int h, int dpi, Surface surface, Handler handler);

        void stop();
    }
}
