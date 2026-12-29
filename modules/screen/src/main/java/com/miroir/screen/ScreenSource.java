package com.miroir.screen;

import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.view.Surface;

import com.miroir.core.Screen;

/** What the phone shows, through Android's screen capture (MediaProjection). */
public final class ScreenSource implements Screen {
    @Override public String id() { return "screen"; }
    /** A smaller size is a new capture: fewer pixels recorded */
    @Override public int tuned() { return com.miroir.core.Tuned.SIZE; }
    @Override public String label() { return "Screen"; }

    @Override
    public Capture open(Context context, int resultCode, Intent answer, Runnable onStop, Handler handler) {
        MediaProjectionManager mpm = (MediaProjectionManager) context.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (mpm == null) throw new IllegalStateException("MediaProjectionManager unavailable");
        MediaProjection projection = mpm.getMediaProjection(resultCode, answer);
        if (projection == null) throw new IllegalStateException("getMediaProjection returned null");
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { onStop.run(); }
        }, handler);
        return new Capture() {
            @Override public MediaProjection projection() { return projection; }

            @Override public VirtualDisplay mirror(int w, int h, int dpi, Surface surface, Handler h2) {
                VirtualDisplay d = projection.createVirtualDisplay("Miroir", w, h, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, h2);
                if (d == null) throw new IllegalStateException("createVirtualDisplay returned null");
                return d;
            }

            @Override public void stop() {
                try { projection.stop(); } catch (Exception ignored) { }
            }
        };
    }
}
