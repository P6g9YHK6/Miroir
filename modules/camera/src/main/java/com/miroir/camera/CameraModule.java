package com.miroir.camera;

import android.content.Context;
import android.os.Handler;
import android.view.Surface;

import com.miroir.core.Camera;

import java.util.List;

/** The phone's cameras: on top of the screen, instead of it, or two at once. */
public final class CameraModule implements Camera {
    @Override public String id() { return "camera"; }
    @Override public String label() { return "Camera"; }

    @Override public List<Lens> lenses(Context context) { return CameraFeed.lenses(context); }

    @Override public boolean together(Context context, Lens a, Lens b) { return CameraFeed.together(context, a, b); }

    @Override public Feed feed(Context context, Lens lens, Surface target, Handler handler) {
        return new CameraFeed(context, lens, target, handler);
    }
}
