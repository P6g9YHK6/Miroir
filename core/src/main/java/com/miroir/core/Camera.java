package com.miroir.core;

import android.content.Context;
import android.os.Handler;
import android.util.Size;
import android.view.Surface;

import java.util.List;
import java.util.Locale;

/** The phone's cameras, each sending its picture into a surface the compositor draws. */
public interface Camera extends Module {
    /** The lenses an app may use, the side's main lens first. */
    List<Lens> lenses(Context context);

    /** Whether Android lists the two lenses' cameras as able to run at once; true when it doesn't say. */
    boolean together(Context context, Lens a, Lens b);

    /** A feed of {@code lens} into {@code target}, not opened yet; {@code target} may be null to ask its size. */
    Feed feed(Context context, Lens lens, Surface target, Handler handler);

    /** The lens kept as {@code key}, else the side's main lens, else any. */
    static Lens find(List<Lens> lenses, String key, boolean front) {
        Lens side = null;
        for (Lens l : lenses) {
            if (l.key().equals(key)) return l;
            if (l.front == front && side == null) side = l;
        }
        return side != null ? side : lenses.isEmpty() ? null : lenses.get(0);
    }

    /**
     * How far clockwise the compositor turns the camera's picture. The camera already hands it over
     * upright for the phone held upright, so following the phone means turning back what the screen
     * turned. A fixed turn ignores the phone.
     */
    static int turn(int displayDegrees, int fixed) {
        return fixed >= 0 ? fixed % 360 : (360 - displayDegrees) % 360;
    }

    /** A lens, as the camera page shows it and the settings keep it. */
    final class Lens {
        public final String cameraId;
        /** The lens behind a switching camera, or null to let the camera choose. */
        public final String physicalId;
        public final boolean front;
        /** Field of view compared with the side's main lens: .5 for an ultra wide, 3 for a telephoto. */
        public float zoom = 1;
        public final int megapixels;
        public final float aperture;
        public final float equivalent;

        public Lens(String cameraId, String physicalId, boolean front, int megapixels, float aperture, float equivalent) {
            this.cameraId = cameraId;
            this.physicalId = physicalId;
            this.front = front;
            this.megapixels = megapixels;
            this.aperture = aperture;
            this.equivalent = equivalent;
        }

        /** How the settings keep it. */
        public String key() { return physicalId == null ? cameraId : cameraId + "/" + physicalId; }

        public String zoomLabel() {
            float z = Math.round(zoom * 10) / 10f;
            return (z == Math.round(z) ? String.valueOf(Math.round(z)) : String.format(Locale.ROOT, "%.1f", z).replaceFirst("^0", "")) + "×";
        }

    }

    interface Feed {
        /** The stream's frame rate: the camera needn't run faster. */
        void setFps(int fps);

        /** Whether its picture comes lying on its side. */
        boolean sideways();

        /** The output size closest to {@code longEdge} on its long side. */
        Size size(int longEdge);

        Lens lens();

        /** Told once when the camera fails or is taken away, not when it's closed. */
        void setOnFail(Runnable r);

        void open() throws Exception;

        boolean hasTorch();

        /** The flashlight, autofocus, and the zoom from 0 (widest) to 1 (closest). */
        void setControls(boolean torch, boolean autoFocus, float zoom);

        /** The zoom ratios it goes from and to. */
        float[] zoomRange();

        void close();
    }
}
