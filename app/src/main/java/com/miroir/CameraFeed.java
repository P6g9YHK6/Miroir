package com.miroir;

import com.miroir.core.ErrorReporter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.graphics.Rect;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.os.Handler;
import android.util.Size;
import android.util.SizeF;
import android.view.Surface;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * One of the phone's cameras, sending its picture into a surface. Also lists the lenses an app
 * may use: the cameras Android lists, and on Android 9 and newer the separate lenses behind a
 * camera that switches between them by itself.
 */
final class CameraFeed {

    /** A lens, as the camera page shows it and the settings keep it. */
    static final class Lens {
        final String cameraId;
        /** The lens behind a switching camera, or null to let the camera choose. */
        final String physicalId;
        final boolean front;
        /** Field of view compared with the side's main lens: .5 for an ultra wide, 3 for a telephoto. */
        float zoom = 1;
        final int megapixels;
        final float aperture;
        final float equivalent;

        Lens(String cameraId, String physicalId, boolean front, int megapixels, float aperture, float equivalent) {
            this.cameraId = cameraId;
            this.physicalId = physicalId;
            this.front = front;
            this.megapixels = megapixels;
            this.aperture = aperture;
            this.equivalent = equivalent;
        }

        /** How the settings keep it. */
        String key() { return physicalId == null ? cameraId : cameraId + "/" + physicalId; }

        String zoomLabel() {
            float z = Math.round(zoom * 10) / 10f;
            return (z == Math.round(z) ? String.valueOf(Math.round(z)) : String.format(Locale.ROOT, "%.1f", z).replaceFirst("^0", "")) + "×";
        }

        int nameRes() {
            if (zoom < .8f) return front ? R.string.lens_wide : R.string.lens_ultra_wide;
            if (zoom > 1.4f) return R.string.lens_tele;
            return R.string.lens_main;
        }
    }

    private final CameraManager manager;
    private final Lens lens;
    private final Surface target;
    private final Handler handler;
    private CameraDevice device;
    private CameraCaptureSession session;
    private CaptureRequest.Builder request;
    private volatile boolean closed;
    /** What an NVR asked for: the flashlight, autofocus, and the zoom from 0 (widest) to 1 (closest). */
    private volatile boolean torch, autoFocus = true;
    private volatile float zoom;
    /** The stream's frame rate: the camera needn't run faster. 0 leaves it to the camera. */
    private volatile int fps;
    private volatile CameraCharacteristics characteristics;
    /** Told once when the camera fails or is taken away, not when it's closed. */
    private volatile Runnable onFail;

    CameraFeed(Context context, Lens lens, Surface target, Handler handler) {
        this.manager = context.getSystemService(CameraManager.class);
        this.lens = lens;
        this.target = target;
        this.handler = handler;
    }

    /** Asked once: each ask is a call into the camera service, and zooming asks 20 times a second. */
    private CameraCharacteristics characteristics() throws CameraAccessException {
        CameraCharacteristics c = characteristics;
        if (c == null) characteristics = c = manager.getCameraCharacteristics(lens.cameraId);
        return c;
    }

    /** Runs the camera no faster than the stream needs, when it offers such a range. */
    void setFps(int fps) {
        if (this.fps == fps) return;
        this.fps = fps;
        handler.post(this::applyControls);
    }

    /**
     * Of the camera's frame rate ranges, the slowest one that still reaches {@code fps}; among
     * those, the one that may go lowest, so it can expose longer in the dark. Null if none fits.
     */
    static int[] fpsRange(int[][] ranges, int fps) {
        int[] best = null;
        for (int[] r : ranges) {
            if (r[1] < fps) continue;
            if (best == null || r[1] < best[1] || (r[1] == best[1] && r[0] < best[0])) best = r;
        }
        return best;
    }

    /** Every lens on this phone, back ones first, each side's main lens first, then by zoom. */
    static List<Lens> lenses(Context context) {
        List<Lens> out = new ArrayList<>();
        CameraManager m = context.getSystemService(CameraManager.class);
        if (m == null) return out;
        String[] ids;
        try { ids = m.getCameraIdList(); } catch (Exception e) { return out; }
        Lens mainBack = null, mainFront = null;
        for (String id : ids) {
            CameraCharacteristics c;
            try { c = m.getCameraCharacteristics(id); } catch (Exception e) { continue; }
            Integer facing = c.get(CameraCharacteristics.LENS_FACING);
            if (facing == null || facing == CameraCharacteristics.LENS_FACING_EXTERNAL || !canShow(c)) continue;
            boolean front = facing == CameraCharacteristics.LENS_FACING_FRONT;
            Lens own = describe(id, null, front, c);
            if (own == null) continue;
            addUnlessSame(out, own);
            if (front && mainFront == null) mainFront = own;
            if (!front && mainBack == null) mainBack = own;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                for (String physical : c.getPhysicalCameraIds()) {
                    try {
                        Lens l = describe(id, physical, front, m.getCameraCharacteristics(physical));
                        if (l != null) addUnlessSame(out, l);
                    } catch (Exception ignored) {
                        // a lens this phone lists but won't describe: leave it out
                    }
                }
            }
        }
        for (Lens l : out) {
            Lens main = l.front ? mainFront : mainBack;
            if (main != null && main.equivalent > 0 && l.equivalent > 0) l.zoom = l.equivalent / main.equivalent;
        }
        final Lens mb = mainBack, mf = mainFront;
        Collections.sort(out, (a, b) -> {
            if (a.front != b.front) return a.front ? 1 : -1;
            if (a == mb || a == mf) return -1;
            if (b == mb || b == mf) return 1;
            return Float.compare(a.zoom, b.zoom);
        });
        return out;
    }

    /** The lens kept as {@code key}, else the side's main lens, else any. */
    static Lens find(List<Lens> lenses, String key, boolean front) {
        Lens side = null;
        for (Lens l : lenses) {
            if (l.key().equals(key)) return l;
            if (l.front == front && side == null) side = l;
        }
        return side != null ? side : lenses.isEmpty() ? null : lenses.get(0);
    }

    private static boolean canShow(CameraCharacteristics c) {
        int[] caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        if (caps == null) return false;
        for (int cap : caps) if (cap == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE) return true;
        return false;
    }

    private static Lens describe(String id, String physical, boolean front, CameraCharacteristics c) {
        Size pixels = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
        SizeF sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        float[] focals = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        float[] apertures = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES);
        int mp = pixels == null ? 0 : Math.round(pixels.getWidth() * (float) pixels.getHeight() / 1_000_000f);
        float equivalent = 0;
        // Focal length over the sensor's diagonal: the same number for the same field of view
        if (sensor != null && focals != null && focals.length > 0) {
            double diagonal = Math.hypot(sensor.getWidth(), sensor.getHeight());
            if (diagonal > 0) equivalent = (float) (focals[0] / diagonal);
        }
        return new Lens(id, physical, front, mp, apertures != null && apertures.length > 0 ? apertures[0] : 0, equivalent);
    }

    /** Two names for the same lens (a camera both alone and behind a switching one) show once. */
    private static void addUnlessSame(List<Lens> out, Lens l) {
        for (Lens o : out) {
            if (o.front == l.front && o.megapixels == l.megapixels && Math.abs(o.equivalent - l.equivalent) < .005f
                && (o.physicalId == null) == (l.physicalId == null)) return;
        }
        out.add(l);
    }

    /**
     * Whether the lens sits sideways in the phone. Its pictures then come out of the camera already
     * turned upright, so their width and height swap places.
     */
    boolean sideways() {
        try {
            Integer s = characteristics().get(CameraCharacteristics.SENSOR_ORIENTATION);
            return s != null && s % 180 != 0;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * How far clockwise the compositor turns the camera's picture. The camera already hands it over
     * upright for the phone held upright (the lens's own angle is taken care of there), so following
     * the phone means turning back what the screen turned. A fixed turn ignores the phone.
     */
    static int turn(int displayDegrees, int fixed) {
        return fixed >= 0 ? fixed % 360 : (360 - displayDegrees) % 360;
    }

    /** The output size closest to {@code longEdge} on its long side, in the sensor's shape. */
    Size size(int longEdge) {
        try {
            String id = lens.physicalId != null ? lens.physicalId : lens.cameraId;
            StreamConfigurationMap map = manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes = map != null ? map.getOutputSizes(SurfaceTexture.class) : null;
            if (sizes == null || sizes.length == 0) return new Size(1280, 720);
            Size best = sizes[0];
            for (Size s : sizes) {
                int d = Math.abs(Math.max(s.getWidth(), s.getHeight()) - longEdge);
                int bd = Math.abs(Math.max(best.getWidth(), best.getHeight()) - longEdge);
                // Same distance: the wider shape, which is what most cameras record in
                if (d < bd || (d == bd && s.getWidth() * best.getHeight() > best.getWidth() * s.getHeight())) best = s;
            }
            return best;
        } catch (Exception e) {
            return new Size(1280, 720);
        }
    }

    Lens lens() { return lens; }

    void setOnFail(Runnable r) { onFail = r; }

    /**
     * Whether Android lists the two lenses' cameras as able to run at once (Android 11 and newer).
     * Older phones, and phones that list nothing, may still manage: true then, and Miroir tries.
     */
    static boolean together(Context context, Lens a, Lens b) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true;
        try {
            java.util.Set<java.util.Set<String>> sets = context.getSystemService(CameraManager.class).getConcurrentCameraIds();
            if (sets.isEmpty()) return true;
            for (java.util.Set<String> s : sets) if (s.contains(a.cameraId) && s.contains(b.cameraId)) return true;
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    private void failed() {
        Runnable r = onFail;
        onFail = null;
        if (r != null && !closed) r.run();
    }

    @SuppressLint("MissingPermission") // checked by the caller, which knows what to say
    void open() throws CameraAccessException {
        manager.openCamera(lens.cameraId, new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice d) {
                if (closed) { d.close(); return; }
                device = d;
                startSession(d);
            }
            @Override public void onDisconnected(CameraDevice d) {
                ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, "Camera taken by another app");
                d.close();
                failed();
            }
            @Override public void onError(CameraDevice d, int error) {
                ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, "Camera error " + error);
                d.close();
                failed();
            }
        }, handler);
    }

    @SuppressWarnings("deprecation") // the list form is the only one before Android 9
    private void startSession(CameraDevice d) {
        CameraCaptureSession.StateCallback cb = new CameraCaptureSession.StateCallback() {
            @Override public void onConfigured(CameraCaptureSession s) {
                if (closed) { s.close(); return; }
                session = s;
                try {
                    CaptureRequest.Builder b = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                    b.addTarget(target);
                    request = b;
                    applyControls();
                } catch (Exception e) {
                    ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, "Camera wouldn't start: " + e.getMessage());
                }
            }
            @Override public void onConfigureFailed(CameraCaptureSession s) {
                ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, "Camera refused its output");
                failed();
            }
        };
        try {
            if (lens.physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                OutputConfiguration o = new OutputConfiguration(target);
                o.setPhysicalCameraId(lens.physicalId);
                d.createCaptureSessionByOutputConfigurations(Collections.singletonList(o), cb, handler);
            } else {
                d.createCaptureSession(Collections.singletonList(target), cb, handler);
            }
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, "Camera session failed: " + e.getMessage());
            failed();
        }
    }

    /** Whether this lens has a light to turn on. */
    boolean hasTorch() {
        try {
            Boolean f = characteristics().get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            return f != null && f;
        } catch (Exception e) {
            return false;
        }
    }

    /** Sets what an NVR asks for; kept for when the camera opens if it isn't yet. */
    void setControls(boolean torch, boolean autoFocus, float zoom) {
        this.torch = torch;
        this.autoFocus = autoFocus;
        this.zoom = Math.max(0, Math.min(1, zoom));
        handler.post(this::applyControls);
    }

    /** Runs on the camera's handler. */
    private void applyControls() {
        CaptureRequest.Builder b = request;
        CameraCaptureSession s = session;
        if (b == null || s == null || closed) return;
        try {
            CameraCharacteristics c = characteristics();
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            android.util.Range<Integer>[] ranges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if (fps > 0 && ranges != null) {
                int[][] all = new int[ranges.length][];
                for (int i = 0; i < ranges.length; i++) all[i] = new int[]{ranges[i].getLower(), ranges[i].getUpper()};
                int[] r = fpsRange(all, fps);
                if (r != null) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new android.util.Range<>(r[0], r[1]));
            }
            b.set(CaptureRequest.FLASH_MODE, torch ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            b.set(CaptureRequest.CONTROL_AF_MODE, autoFocus && has(c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES),
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) ? CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO : CaptureRequest.CONTROL_AF_MODE_OFF);
            setZoom(b, c, zoom);
            s.setRepeatingRequest(b.build(), null, handler);
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, "Camera wouldn't take the change: " + e.getMessage());
        }
    }

    /** The zoom ratio between the lens's own limits on Android 11 and later, a crop before that. */
    private static void setZoom(CaptureRequest.Builder b, CameraCharacteristics c, float z) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.util.Range<Float> range = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
            if (range != null) {
                // From 1x, not from the widest: zoom 0 is the lens as chosen in the app
                float low = Math.max(1f, range.getLower()), high = Math.max(low, range.getUpper());
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoomRatio(low, high, z));
                return;
            }
        }
        Float max = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        Rect active = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (max == null || active == null || max <= 1) return;
        b.set(CaptureRequest.SCALER_CROP_REGION, cropFor(active.width(), active.height(), zoomRatio(1, max, z)));
    }

    /** The ratios at zoom 0 and 1, as {@link #setZoom} uses them, for viewers to show. */
    float[] zoomRange() {
        try {
            CameraCharacteristics c = characteristics();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.util.Range<Float> range = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
                if (range != null) {
                    float low = Math.max(1f, range.getLower());
                    return new float[]{low, Math.max(low, range.getUpper())};
                }
            }
            Float max = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
            return new float[]{1, max != null ? Math.max(1f, max) : 1};
        } catch (Exception e) {
            return new float[]{1, 1};
        }
    }

    /**
     * The ratio for a zoom of {@code z} (0 to 1): each step multiplies, so 0.1 zooms as much at
     * the wide end as at the long one (on a 30x phone, 0.1 is 1.4x and 0.5 is 5.5x).
     */
    static float zoomRatio(float low, float high, float z) {
        return (float) (low * Math.pow(high / low, Math.max(0, Math.min(1, z))));
    }

    /** The middle of the sensor that a zoom of {@code ratio} shows. */
    static Rect cropFor(int w, int h, float ratio) {
        int cw = Math.round(w / Math.max(1f, ratio)), ch = Math.round(h / Math.max(1f, ratio));
        int x = (w - cw) / 2, y = (h - ch) / 2;
        return new Rect(x, y, x + cw, y + ch);
    }

    private static boolean has(int[] modes, int mode) {
        if (modes == null) return false;
        for (int m : modes) if (m == mode) return true;
        return false;
    }

    void close() {
        closed = true;
        handler.post(() -> {
            if (session != null) { try { session.close(); } catch (Exception ignored) {} session = null; }
            if (device != null) { try { device.close(); } catch (Exception ignored) {} device = null; }
        });
    }
}
