package com.miroir;

import com.miroir.core.ErrorReporter;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * Mixes the screen and a camera into the stream's surface, the H.264 encoder's or the JPEG
 * reader's, with OpenGL. The virtual display draws into {@link #screenInput}, the camera into
 * {@link #cameraInput}. It can also put the date and time in the picture, hand small grey
 * copies of it to a {@link MotionDetector}, and run the video chain over it, crops too. Only used while one of these is on: otherwise the
 * screen goes straight into the stream.
 */
final class Compositor {

    static final int INSTEAD = com.miroir.core.CameraLayout.INSTEAD, OVER = com.miroir.core.CameraLayout.OVER;
    static final int TOP_LEFT = com.miroir.core.CameraLayout.TOP_LEFT, TOP_RIGHT = com.miroir.core.CameraLayout.TOP_RIGHT,
        BOTTOM_LEFT = com.miroir.core.CameraLayout.BOTTOM_LEFT, BOTTOM_RIGHT = com.miroir.core.CameraLayout.BOTTOM_RIGHT;
    static final int SMALL = com.miroir.core.CameraLayout.SMALL, MEDIUM = com.miroir.core.CameraLayout.MEDIUM, LARGE = com.miroir.core.CameraLayout.LARGE;
    /** With a second camera, the camera alone: one big and the other in a corner, side by side, or one above the other. */
    static final int BUBBLE = com.miroir.core.CameraLayout.BUBBLE, SIDE = com.miroir.core.CameraLayout.SIDE, STACK = com.miroir.core.CameraLayout.STACK;

    private static final int EGL_RECORDABLE_ANDROID = 0x3142;

    private static final String VERTEX =
        "attribute vec2 aPos;\n"
        + "uniform vec4 uRect;\n"     // x, y, width, height in pixels, from the top left
        + "uniform vec2 uOut;\n"
        + "uniform mat4 uTex;\n"
        + "uniform vec2 uFlip;\n"   // -1 to mirror an axis of the whole picture, 1 to leave it
        + "varying vec2 vUv;\n"
        + "varying vec2 vLocal;\n"
        + "void main() {\n"
        + "  vec2 p = uRect.xy + aPos * uRect.zw;\n"
        + "  gl_Position = vec4((p.x / uOut.x * 2.0 - 1.0) * uFlip.x, (1.0 - p.y / uOut.y * 2.0) * uFlip.y, 0.0, 1.0);\n"
        + "  vUv = (uTex * vec4(aPos.x, 1.0 - aPos.y, 0.0, 1.0)).xy;\n"
        + "  vLocal = aPos;\n"
        + "}\n";

    /** For the mods (the date stamp...): a plain picture, already multiplied by its alpha. */
    private static final String FRAGMENT_2D =
        "precision mediump float;\n"
        + "uniform sampler2D uImage;\n"
        + "uniform float uGray;\n"
        + "varying vec2 vUv;\n"
        + "varying vec2 vLocal;\n"
        + "void main() {\n"
        + "  vec4 c = texture2D(uImage, vUv);\n"
        + "  c.rgb = mix(c.rgb, vec3(dot(c.rgb, vec3(0.299, 0.587, 0.114))), uGray);\n"
        + "  gl_FragColor = c;\n"
        + "}\n";

    /** The size of the grey copies motion detection looks at. */
    static final int SAMPLE_W = 64, SAMPLE_H = 48;
    private static final long SAMPLE_EVERY_MS = 250, TICK_MS = 500;

    /** Hears what motion detection finds. Called on the compositor's thread. */
    interface MotionListener {
        /** {@code changed}: motion started or ended with this copy. */
        void motion(boolean on, boolean changed, float level, float threshold);
    }

    private static final String FRAGMENT =
        "#extension GL_OES_EGL_image_external : require\n"
        + "precision mediump float;\n"
        + "uniform samplerExternalOES uImage;\n"
        + "uniform vec2 uSize;\n"
        + "uniform float uRadius;\n"
        + "uniform float uGray;\n"   // 1 for gray, 0 for the colors
        + "varying vec2 vUv;\n"
        + "varying vec2 vLocal;\n"
        + "void main() {\n"
        + "  vec4 c = texture2D(uImage, vUv);\n"
        + "  c.rgb = mix(c.rgb, vec3(dot(c.rgb, vec3(0.299, 0.587, 0.114))), uGray);\n"
        + "  if (uRadius > 0.0) {\n"
        + "    vec2 q = abs(vLocal * uSize - uSize * 0.5) - (uSize * 0.5 - uRadius);\n"
        + "    float d = length(max(q, 0.0)) - uRadius;\n"
        + "    c.a *= clamp(0.5 - d, 0.0, 1.0);\n"
        + "  }\n"
        + "  gl_FragColor = c;\n"
        + "}\n";

    private final HandlerThread thread = new HandlerThread("Compositor");
    private final Handler handler;
    private final Runnable draw = this::draw;

    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLConfig config;
    private EGLSurface out = EGL14.EGL_NO_SURFACE, spare = EGL14.EGL_NO_SURFACE;
    private int outW, outH;
    /**
     * The size of the picture the chain is at now: the stream's, or bigger before a crop that comes
     * after something drawn, so that what's left of it fills the stream.
     */
    private int cw, ch;
    /** Biggest side a picture before a crop may have. */
    private int maxSide = 4096;

    private int program, aPos, uRect, uOut, uTex, uSize, uRadius, uFlip, uGray;
    private int program2d, aPos2d, uRect2d, uOut2d, uTex2d, uFlip2d, uGray2d;

    // How the picture looks as it's drawn: the looks of the steps before the first one that draws
    private boolean gray, flipX, flipY;
    private final float[] flip = new float[16];

    // The video composer's chain, run top to bottom over the picture
    private volatile com.miroir.core.Composer<com.miroir.core.VideoStep> mods;
    private final java.util.Map<Object, Integer> modTextures = new java.util.HashMap<>();
    // Two pictures the chain draws into when a step changes the look of what's drawn before it
    private final int[] passFbo = new int[2], passTex = new int[2];
    private int passW, passH, target;

    private volatile MotionDetector detector;
    private volatile MotionListener motionListener;
    private int sampleFbo, sampleTex;
    private long lastSample;
    private ByteBuffer sampleBuf;
    private byte[] sampleLuma;
    private final Runnable tick = this::tick;
    private FloatBuffer quad;

    private int screenTex, cameraTex, camera2Tex;
    private SurfaceTexture screenTexture, cameraTexture, camera2Texture;
    private Surface screenSurface, cameraSurface, camera2Surface;
    private final float[] screenMatrix = new float[16], cameraMatrix = new float[16], camera2Matrix = new float[16];
    private final float[] turn = new float[16], mixed = new float[16];
    private final float[] cut = new float[16], cropped = new float[16], passMatrix = new float[16];
    /** The whole screen's size as the virtual display draws it. */
    private volatile int screenW, screenH;
    /** What the crops before the chain's first drawing cut off the screen, at no cost. */
    private Crop crop = Crop.NONE;
    private boolean screenNew, cameraNew, camera2New, haveScreen, haveCamera, haveCamera2, drawPending;
    private long lastDraw;

    private volatile int mode = OVER, corner = BOTTOM_RIGHT, size = MEDIUM, fps;
    private volatile int cameraRotation, cameraW = 1280, cameraH = 720;
    private volatile int camera2Rotation, camera2W = 1280, camera2H = 720, layout = BUBBLE;
    /** The stream surface stopped taking pictures, already reported. */
    private boolean lostOutput;

    Compositor(Surface output, int w, int h, int fps) throws Exception {
        this(output, w, h, w, h, fps);
    }

    /** The screen comes {@code screenW} by {@code screenH}, and what the chain's crops leave of it fills the {@code w} by {@code h} stream. */
    Compositor(Surface output, int w, int h, int screenW, int screenH, int fps) throws Exception {
        this.fps = fps;
        this.frameMs = 1000L / Math.max(1, fps);
        this.screenW = screenW;
        this.screenH = screenH;
        thread.start();
        handler = new Handler(thread.getLooper());
        try {
            onThread(() -> {
                setUp();
                screenTex = texture();
                screenTexture = new SurfaceTexture(screenTex);
                screenTexture.setDefaultBufferSize(screenW, screenH);
                screenTexture.setOnFrameAvailableListener(t -> { screenNew = true; schedule(); }, handler);
                screenSurface = new Surface(screenTexture);
                cameraTex = texture();
                cameraTexture = new SurfaceTexture(cameraTex);
                cameraTexture.setOnFrameAvailableListener(t -> { cameraNew = true; schedule(); }, handler);
                cameraSurface = new Surface(cameraTexture);
                camera2Tex = texture();
                camera2Texture = new SurfaceTexture(camera2Tex);
                camera2Texture.setOnFrameAvailableListener(t -> { camera2New = true; schedule(); }, handler);
                camera2Surface = new Surface(camera2Texture);
                attach(output, w, h);
                return null;
            });
        } catch (Exception e) {
            release();
            throw e;
        }
    }

    /** Where the virtual display draws the screen. */
    Surface screenInput() { return screenSurface; }

    /** Where the camera draws, at the size it was asked for. */
    Surface cameraInput(int w, int h) {
        cameraTexture.setDefaultBufferSize(w, h);
        return cameraSurface;
    }

    /** Where the second camera draws. */
    Surface camera2Input(int w, int h) {
        camera2Texture.setDefaultBufferSize(w, h);
        return camera2Surface;
    }

    Handler handler() { return handler; }

    /** A new stream surface after a rotation or a new setting; the screen comes at its new size. */
    void setOutput(Surface output, int w, int h) throws Exception {
        setOutput(output, w, h, w, h);
    }

    /** As {@link #setOutput(Surface, int, int)}, with the screen at its own size and what the crops leave of it in the stream. */
    void setOutput(Surface output, int w, int h, int screenW, int screenH) throws Exception {
        this.screenW = screenW;
        this.screenH = screenH;
        onThread(() -> {
            screenTexture.setDefaultBufferSize(screenW, screenH);
            attach(output, w, h);
            return null;
        });
    }

    /** Lets go of the stream surface before it closes; draws nothing until {@link #setOutput}. */
    void clearOutput() {
        try {
            onThread(() -> { detach(); return null; });
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, "Compositor busy while letting go: " + e.getMessage());
        }
    }

    void setFps(int fps) { this.fps = fps; frameMs = 1000L / Math.max(1, fps); }

    // The time between drawings, which may be seconds below one frame a second
    private volatile long frameMs;

    void setFrameMs(long ms) { frameMs = Math.max(1, ms); }

    private volatile boolean screenOff;

    /** With the phone's screen off, its last picture is stale and often caught mid-animation: the camera takes it all. */
    void setScreenOff(boolean off) {
        screenOff = off;
        handler.post(draw);
    }

    /** The chain to run, kept as it changes. */
    void setMods(com.miroir.core.Composer<com.miroir.core.VideoStep> mods) {
        this.mods = mods;
    }

    private java.util.List<com.miroir.core.VideoStep> steps() {
        com.miroir.core.Composer<com.miroir.core.VideoStep> m = mods;
        return m != null ? m.on() : java.util.Collections.emptyList();
    }

    /** A mod was turned on or off: drawn again now, and kept drawn while it changes by itself. */
    void modsChanged() {
        handler.post(this::draw);
        ticking();
    }

    /** The shortest redraw interval of the mods that are on, 0 when none needs one. */
    private long modTick() {
        long ms = 0;
        for (com.miroir.core.VideoStep m : steps()) if (m.redrawMs() > 0) ms = ms == 0 ? m.redrawMs() : Math.min(ms, m.redrawMs());
        return ms;
    }

    /** Motion detection on the picture as streamed; null stops it. */
    void setMotion(MotionDetector d, MotionListener listener) {
        motionListener = listener;
        if (detector == d) return;
        detector = d;
        if (d != null) d.reset();
        ticking();
    }

    /** The camera went away: draw the screen alone until it comes back. */
    void cameraGone() {
        handler.post(() -> { haveCamera = false; haveCamera2 = false; draw(); });
    }

    /** The second camera went away: the first takes its place alone. */
    void camera2Gone() {
        handler.post(() -> { haveCamera2 = false; draw(); });
    }

    /** A timer while a mod or motion need one: a still screen sends no frames to draw on. */
    private void ticking() {
        handler.removeCallbacks(tick);
        long ms = tickMs();
        if (ms > 0) handler.postDelayed(tick, ms);
    }

    private long tickMs() {
        long mod = modTick();
        return detector == null ? mod : mod == 0 ? TICK_MS : Math.min(mod, TICK_MS);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (com.miroir.core.VideoStep m : steps()) {
            if (m.changed(now)) { schedule(); break; }
        }
        MotionDetector d = detector;
        MotionListener l = motionListener;
        if (d != null && d.check(now) && l != null) l.motion(false, true, d.level(), d.threshold());
        long ms = tickMs();
        if (ms > 0) handler.postDelayed(tick, ms);
    }

    void setLayout(int mode, int corner, int size) {
        setLayout(mode, corner, size, layout);
    }

    /** As {@link #setLayout(int, int, int)}, with how two cameras share the picture when the camera is alone. */
    void setLayout(int mode, int corner, int size, int layout) {
        this.mode = mode;
        this.corner = corner;
        this.size = Math.max(SMALL, Math.min(LARGE, size));
        this.layout = layout == SIDE || layout == STACK ? layout : BUBBLE;
        handler.post(draw);
    }

    /** As {@link #setCamera}, for the second camera. */
    void setCamera2(int rotation, int w, int h) {
        if (rotation == camera2Rotation && w == camera2W && h == camera2H) return;
        camera2Rotation = rotation;
        camera2W = w;
        camera2H = h;
        handler.post(() -> { haveCamera2 = false; draw(); });
    }

    /** How the camera's picture turns to stand up, and its size as it comes from the camera. */
    void setCamera(int rotation, int w, int h) {
        if (rotation == cameraRotation && w == cameraW && h == cameraH) return;
        cameraRotation = rotation;
        cameraW = w;
        cameraH = h;
        handler.post(() -> { haveCamera = false; draw(); });
    }

    void release() {
        handler.post(() -> {
            handler.removeCallbacks(draw);
            handler.removeCallbacks(tick);
            if (screenSurface != null) screenSurface.release();
            if (cameraSurface != null) cameraSurface.release();
            if (camera2Surface != null) camera2Surface.release();
            if (camera2Texture != null) camera2Texture.release();
            if (screenTexture != null) screenTexture.release();
            if (cameraTexture != null) cameraTexture.release();
            detach();
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (spare != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, spare);
                EGL14.eglDestroyContext(display, context);
                EGL14.eglReleaseThread();
                EGL14.eglTerminate(display);
            }
            display = EGL14.EGL_NO_DISPLAY;
            thread.quitSafely();
        });
    }

    private <T> T onThread(Callable<T> work) throws Exception {
        FutureTask<T> task = new FutureTask<>(work);
        handler.post(task);
        return task.get(3, TimeUnit.SECONDS);
    }

    private void setUp() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) throw new IllegalStateException("No EGL");
        int[] attrs = {
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] count = new int[1];
        if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) || count[0] == 0) {
            throw new IllegalStateException("No EGL config for the stream");
        }
        config = configs[0];
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        if (context == EGL14.EGL_NO_CONTEXT) throw new IllegalStateException("No EGL context");
        // A small surface of its own, so there is a context to build the textures in
        spare = EGL14.eglCreatePbufferSurface(display, config, new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        EGL14.eglMakeCurrent(display, spare, spare, context);

        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT));
        GLES20.glLinkProgram(program);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("Shaders: " + GLES20.glGetProgramInfoLog(program));
        aPos = GLES20.glGetAttribLocation(program, "aPos");
        uRect = GLES20.glGetUniformLocation(program, "uRect");
        uOut = GLES20.glGetUniformLocation(program, "uOut");
        uTex = GLES20.glGetUniformLocation(program, "uTex");
        uSize = GLES20.glGetUniformLocation(program, "uSize");
        uRadius = GLES20.glGetUniformLocation(program, "uRadius");
        uFlip = GLES20.glGetUniformLocation(program, "uFlip");
        uGray = GLES20.glGetUniformLocation(program, "uGray");
        program2d = GLES20.glCreateProgram();
        GLES20.glAttachShader(program2d, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
        GLES20.glAttachShader(program2d, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_2D));
        GLES20.glLinkProgram(program2d);
        GLES20.glGetProgramiv(program2d, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("Shaders: " + GLES20.glGetProgramInfoLog(program2d));
        aPos2d = GLES20.glGetAttribLocation(program2d, "aPos");
        uRect2d = GLES20.glGetUniformLocation(program2d, "uRect");
        uOut2d = GLES20.glGetUniformLocation(program2d, "uOut");
        uTex2d = GLES20.glGetUniformLocation(program2d, "uTex");
        uFlip2d = GLES20.glGetUniformLocation(program2d, "uFlip");
        uGray2d = GLES20.glGetUniformLocation(program2d, "uGray");
        int[] most = new int[1];
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, most, 0);
        if (most[0] > 0) maxSide = Math.min(maxSide, most[0]);
        // A bitmap's first row is its top: undo the flip the vertex shader makes for camera pictures
        Matrix.setIdentityM(flip, 0);
        Matrix.translateM(flip, 0, 0, 1, 0);
        Matrix.scaleM(flip, 0, 1, -1, 1);
        quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(new float[]{0, 0, 1, 0, 0, 1, 1, 1}).position(0);
        Matrix.setIdentityM(screenMatrix, 0);
        Matrix.setIdentityM(cameraMatrix, 0);
    }

    private static int shader(int type, String source) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, source);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("Shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private static int texture() {
        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, t[0]);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        return t[0];
    }

    private void attach(Surface output, int w, int h) {
        detach();
        // The display that drew here a moment ago lets go of it in the system's own time
        int error = EGL14.EGL_SUCCESS;
        for (int i = 0; i < 40; i++) {
            out = EGL14.eglCreateWindowSurface(display, config, output, new int[]{EGL14.EGL_NONE}, 0);
            if (out != EGL14.EGL_NO_SURFACE) break;
            error = EGL14.eglGetError();
            if (error != EGL14.EGL_BAD_ALLOC) break;
            SystemClock.sleep(25);
        }
        if (out == EGL14.EGL_NO_SURFACE) throw new IllegalStateException("Can't draw into the stream, EGL error 0x" + Integer.toHexString(error));
        outW = w;
        outH = h;
        haveScreen = false;
        lostOutput = false;
        // Frames that came while there was nowhere to draw are still waiting to be taken, and
        // their senders hold back until they are: nothing would ever draw again otherwise
        drawPending = false;
        handler.post(draw);
    }

    private void detach() {
        if (out != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(display, out);
            out = EGL14.EGL_NO_SURFACE;
        }
    }

    /** Draws when a new picture came, but no more often than the frame rate. */
    private void schedule() {
        if (drawPending) return;
        long wait = lastDraw + frameMs - SystemClock.uptimeMillis();
        drawPending = true;
        if (wait > 0) handler.postDelayed(draw, wait); else handler.post(draw);
    }

    private void draw() {
        drawPending = false;
        if (out == EGL14.EGL_NO_SURFACE) return;
        try {
            if (!EGL14.eglMakeCurrent(display, out, out, context)) {
                // Said once per stream surface: it fails the same way every frame
                if (!lostOutput) ErrorReporter.get().warn(ErrorReporter.Source.CAMERA,
                    "Can't draw into the stream, EGL error 0x" + Integer.toHexString(EGL14.eglGetError()));
                lostOutput = true;
                return;
            }
            // Always taken, even when not shown, so the screen never waits for a free buffer
            if (screenNew) {
                screenNew = false;
                screenTexture.updateTexImage();
                screenTexture.getTransformMatrix(screenMatrix);
                haveScreen = true;
            }
            if (cameraNew) {
                cameraNew = false;
                cameraTexture.updateTexImage();
                cameraTexture.getTransformMatrix(cameraMatrix);
                // Once per camera: the line the device test waits for
                if (!haveCamera) ErrorReporter.get().info(ErrorReporter.Source.CAMERA, "Camera picture in the stream");
                haveCamera = true;
            }
            if (camera2New) {
                camera2New = false;
                camera2Texture.updateTexImage();
                camera2Texture.getTransformMatrix(camera2Matrix);
                if (!haveCamera2) ErrorReporter.get().info(ErrorReporter.Source.CAMERA, "Second camera picture in the stream");
                haveCamera2 = true;
            }
            lastDraw = SystemClock.uptimeMillis();
            java.util.List<com.miroir.core.VideoStep> steps = steps();
            int[] plan = plan(steps);
            target = plan[1] >= 0 ? passes(0) : 0;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target);
            GLES20.glViewport(0, 0, cw, ch);
            GLES20.glClearColor(0, 0, 0, 1);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            GLES20.glUseProgram(program);
            GLES20.glUniform2f(uOut, cw, ch);
            look();
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);

            // Without a camera there is nothing else to show with the screen off
            boolean camera = haveCamera && mode != 0;
            int m = screenOff && camera ? INSTEAD : mode;
            sampleMotion(m, camera);
            GLES20.glUseProgram(program);
            GLES20.glUniform2f(uOut, cw, ch);
            look();
            if (m != INSTEAD && haveScreen) drawScreen();
            if (camera) drawCameras(m, true);
            drawMods(steps, plan[0], plan[1]);
            EGLExt.eglPresentationTimeANDROID(display, out, System.nanoTime());
            EGL14.eglSwapBuffers(display, out);
        } catch (RuntimeException e) {
            ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, "Couldn't mix the camera in: " + e.getMessage());
        }
    }

    /**
     * A few times a second, the picture as it will be streamed (without the mods: a clock
     * would look like movement) goes into a small copy for motion detection.
     */
    private void sampleMotion(int m, boolean camera) {
        MotionDetector d = detector;
        long now = System.currentTimeMillis();
        if (d == null || now - lastSample < SAMPLE_EVERY_MS) return;
        lastSample = now;
        if (sampleFbo == 0) {
            int[] ids = new int[1];
            GLES20.glGenTextures(1, ids, 0);
            sampleTex = ids[0];
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sampleTex);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, SAMPLE_W, SAMPLE_H, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glGenFramebuffers(1, ids, 0);
            sampleFbo = ids[0];
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sampleFbo);
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, sampleTex, 0);
            sampleBuf = ByteBuffer.allocateDirect(SAMPLE_W * SAMPLE_H * 4).order(ByteOrder.nativeOrder());
            sampleLuma = new byte[SAMPLE_W * SAMPLE_H];
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sampleFbo);
        GLES20.glViewport(0, 0, SAMPLE_W, SAMPLE_H);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(program);
        GLES20.glUniform2f(uOut, cw, ch);
        look();
        if (m != INSTEAD && haveScreen) drawScreen();
        if (camera) drawCameras(m, false);
        // The bubbles too, but not a clock: it would look like movement
        for (com.miroir.core.VideoStep s : steps()) if (s.live()) s.draw(overlay, now);
        sampleBuf.position(0);
        GLES20.glReadPixels(0, 0, SAMPLE_W, SAMPLE_H, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, sampleBuf);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target);
        GLES20.glViewport(0, 0, cw, ch);
        for (int i = 0, n = SAMPLE_W * SAMPLE_H; i < n; i++) {
            int r = sampleBuf.get(i * 4) & 0xff, g = sampleBuf.get(i * 4 + 1) & 0xff, b = sampleBuf.get(i * 4 + 2) & 0xff;
            sampleLuma[i] = (byte) ((r * 77 + g * 150 + b * 29) >> 8);
        }
        boolean changed = d.update(sampleLuma, SAMPLE_W, SAMPLE_H, now);
        MotionListener l = motionListener;
        if (l != null) l.motion(d.motion(), changed, d.level(), d.threshold());
    }

    /** The look's uniforms for {@code program}, which must be in use. */
    private void look() {
        GLES20.glUniform2f(uFlip, flipX ? -1f : 1f, flipY ? -1f : 1f);
        GLES20.glUniform1f(uGray, gray ? 1f : 0f);
    }

    /**
     * Where the chain's work goes. The looks and crops before the first step that draws are the
     * picture's own (into {@link #gray}, {@link #flipX}, {@link #flipY}, {@link #crop}), which costs
     * nothing. Returns that step's place, and the place of the last step after it that changes the
     * look of what's drawn before it or crops it (-1 for none: then everything goes straight into
     * the stream). Sets the size the chain starts drawing at, {@link #cw} by {@link #ch}.
     */
    // Reused each frame; only the GL thread plans
    private final int[] planOut = new int[2];

    private int[] plan(java.util.List<com.miroir.core.VideoStep> steps) {
        boolean g = false, x = false, y = false;
        Crop c = Crop.NONE;
        int first = 0;
        for (; first < steps.size(); first++) {
            com.miroir.core.VideoStep s = steps.get(first);
            float[] e = s.crop();
            if (e != null) c = c.then(e, x, y);
            g |= s.gray();
            x ^= s.flipX();
            y ^= s.flipY();
            if (s.draws()) break;
        }
        gray = g;
        flipX = x;
        flipY = y;
        crop = c;
        int last = -1;
        // A crop after something drawn cuts a bigger picture, so what's left of it fills the stream
        float kx = 1, ky = 1;
        for (int i = first + 1; i < steps.size(); i++) {
            com.miroir.core.VideoStep s = steps.get(i);
            float[] e = s.crop();
            if (e != null) {
                kx *= 1 - e[0] - e[2];
                ky *= 1 - e[1] - e[3];
            }
            if (e != null || looks(s)) last = i;
        }
        float w = outW / Math.max(.01f, kx), h = outH / Math.max(.01f, ky), most = Math.max(w, h);
        if ((kx < 1 || ky < 1) && most > maxSide) {
            w = w * maxSide / most;
            h = h * maxSide / most;
        }
        cw = Math.max(1, Math.round(w));
        ch = Math.max(1, Math.round(h));
        planOut[0] = first;
        planOut[1] = last;
        return planOut;
    }

    private static boolean looks(com.miroir.core.VideoStep s) {
        return s.gray() || s.flipX() || s.flipY();
    }

    /**
     * The steps from {@code first} on, in order, over the picture already drawn. A look after
     * something drawn takes what's there so far into the other picture, changed; the last one
     * goes into the stream itself, and what's drawn after it too.
     */
    private void drawMods(java.util.List<com.miroir.core.VideoStep> steps, int first, int last) {
        long now = System.currentTimeMillis();
        int cur = 0;
        boolean g = false, x = false, y = false;
        int drawing = 0;
        for (int i = first; i < steps.size(); i++) {
            com.miroir.core.VideoStep s = steps.get(i);
            // The first one's look and crop are already in the picture
            float[] e = i > first ? s.crop() : null;
            if (e != null) {
                // What's there so far, with the looks still to come, cut
                if (i == last) {
                    pass(cur, -1, e, g, x, y);
                } else {
                    pass(cur, 1 - cur, e, g, x, y);
                    cur = 1 - cur;
                }
                g = x = y = false;
            }
            if (i > first) {
                g |= s.gray();
                x ^= s.flipX();
                y ^= s.flipY();
            }
            if (i == last && e == null) {
                pass(cur, -1, null, g, x, y);
                g = x = y = false;
            }
            if (!s.draws()) continue;
            if (target != 0 && (g || x || y)) {
                pass(cur, 1 - cur, null, g, x, y);
                cur = 1 - cur;
                g = x = y = false;
            }
            s.draw(overlay, now);
            drawing++;
        }
        // Pictures of steps no longer in the chain
        if (modTextures.size() > drawing) {
            java.util.Iterator<java.util.Map.Entry<Object, Integer>> it = modTextures.entrySet().iterator();
            while (it.hasNext()) {
                java.util.Map.Entry<Object, Integer> e = it.next();
                if (!steps.contains(e.getKey())) {
                    GLES20.glDeleteTextures(1, new int[]{e.getValue()}, 0);
                    it.remove();
                }
            }
        }
    }

    /** The two pictures the chain draws into, at the size it starts at; returns the first one's framebuffer. */
    private int passes(int which) {
        if (passFbo[0] == 0 || passW != cw || passH != ch) {
            freePasses();
            GLES20.glGenTextures(2, passTex, 0);
            GLES20.glGenFramebuffers(2, passFbo, 0);
            for (int i = 0; i < 2; i++) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, passTex[i]);
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, cw, ch, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, passFbo[i]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, passTex[i], 0);
            }
            passW = cw;
            passH = ch;
        }
        return passFbo[which];
    }

    private void freePasses() {
        if (passFbo[0] == 0) return;
        GLES20.glDeleteFramebuffers(2, passFbo, 0);
        GLES20.glDeleteTextures(2, passTex, 0);
        passFbo[0] = passFbo[1] = 0;
    }

    /**
     * The picture so far, in pass picture {@code from}, into pass picture {@code to} (-1: the
     * stream), gray and flipped as asked, and {@code e} cut off it first when given (left, top,
     * right, bottom, as the picture looks once flipped). Cut, it's drawn bigger: what's left
     * fills as much as the whole did.
     */
    private void pass(int from, int to, float[] e, boolean g, boolean x, boolean y) {
        float l = 0, t = 0, r = 0, b = 0;
        if (e != null) {
            l = x ? e[2] : e[0];
            r = x ? e[0] : e[2];
            t = y ? e[3] : e[1];
            b = y ? e[1] : e[3];
        }
        // The picture so far fills the bottom left cw by ch of its texture, whose rows go up
        float sx = cw / (float) passW, sy = ch / (float) passH;
        Matrix.setIdentityM(passMatrix, 0);
        Matrix.translateM(passMatrix, 0, l * sx, b * sy, 0);
        Matrix.scaleM(passMatrix, 0, (1 - l - r) * sx, (1 - t - b) * sy, 1);
        int fbo = to < 0 ? 0 : passFbo[to];
        int w = to < 0 ? outW : Math.max(1, Math.round(cw * (1 - l - r)));
        int h = to < 0 ? outH : Math.max(1, Math.round(ch * (1 - t - b)));
        int tex = passTex[from];
        target = fbo;
        cw = w;
        ch = h;
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
        GLES20.glViewport(0, 0, w, h);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glUseProgram(program2d);
        GLES20.glUniform2f(uOut2d, w, h);
        GLES20.glUniform2f(uFlip2d, x ? -1f : 1f, y ? -1f : 1f);
        GLES20.glUniform1f(uGray2d, g ? 1f : 0f);
        GLES20.glEnableVertexAttribArray(aPos2d);
        GLES20.glVertexAttribPointer(aPos2d, 2, GLES20.GL_FLOAT, false, 0, quad);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glUniform4f(uRect2d, 0, 0, w, h);
        GLES20.glUniformMatrix4fv(uTex2d, 1, false, passMatrix, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
    }

    private final com.miroir.core.Overlay overlay = new com.miroir.core.Overlay() {
        @Override public int width() { return cw; }
        @Override public int height() { return ch; }

        @Override
        public void image(Object owner, Bitmap b, boolean fresh, float x, float y) {
            Integer tex = modTextures.get(owner);
            if (tex == null) {
                int[] ids = new int[1];
                GLES20.glGenTextures(1, ids, 0);
                tex = ids[0];
                modTextures.put(owner, tex);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
                fresh = true;
            }
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            if (fresh) GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
            GLES20.glUseProgram(program2d);
            GLES20.glUniform2f(uOut2d, cw, ch);
            GLES20.glUniform2f(uFlip2d, 1f, 1f);
            GLES20.glUniform1f(uGray2d, 0f);
            GLES20.glEnableVertexAttribArray(aPos2d);
            GLES20.glVertexAttribPointer(aPos2d, 2, GLES20.GL_FLOAT, false, 0, quad);
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glUniform4f(uRect2d, x, y, b.getWidth(), b.getHeight());
            GLES20.glUniformMatrix4fv(uTex2d, 1, false, flip, 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        }

        @Override
        public void camera(int which, float x, float y, float w, float h, float radius) {
            // The camera alone is the whole picture already; a second one shows once it sends
            if (mode != OVER || !haveCamera || (which == 1 && !haveCamera2)) return;
            GLES20.glUseProgram(program);
            GLES20.glUniform2f(uOut, cw, ch);
            // What's before it in the chain is already in the picture: it comes in as it is
            GLES20.glUniform2f(uFlip, 1f, 1f);
            GLES20.glUniform1f(uGray, 0f);
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad);
            if (which == 1) {
                fit(w / h, camera2Rotation, camera2W, camera2H, camera2Matrix);
                quad(camera2Tex, mixed, x, y, w, h, radius);
            } else {
                fit(w / h, cameraRotation, cameraW, cameraH, cameraMatrix);
                quad(cameraTex, mixed, x, y, w, h, radius);
            }
        }
    };

    /** The part of the screen that is kept, as big as fits in the stream. */
    private void drawScreen() {
        Crop c = crop;
        if (c.none()) {
            quad(screenTex, screenMatrix, 0, 0, cw, ch, 0);
            return;
        }
        // The texture's own coordinates have their origin at the bottom left
        Matrix.setIdentityM(cut, 0);
        Matrix.translateM(cut, 0, c.left / 100f, c.bottom / 100f, 0);
        Matrix.scaleM(cut, 0, (100 - c.left - c.right) / 100f, (100 - c.top - c.bottom) / 100f, 1);
        Matrix.multiplyMM(cropped, 0, screenMatrix, 0, cut, 0);
        float[] r = c.place(cw, ch, screenW, screenH);
        quad(screenTex, cropped, r[0], r[1], r[2], r[3], 0);
    }

    private void quad(int tex, float[] matrix, float x, float y, float w, float h, float radius) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
        GLES20.glUniform4f(uRect, x, y, w, h);
        GLES20.glUniformMatrix4fv(uTex, 1, false, matrix, 0);
        GLES20.glUniform2f(uSize, w, h);
        GLES20.glUniform1f(uRadius, radius);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    /**
     * The camera alone, and the second one once it sends pictures, where the bubble module puts
     * them. Over the screen, the bubbles are steps of the video chain and draw themselves.
     */
    private void drawCameras(int m, boolean round) {
        if (m != INSTEAD) return;
        com.miroir.core.Module found = com.miroir.core.Modules.find("bubble");
        com.miroir.core.CameraLayout l = found instanceof com.miroir.core.CameraLayout ? (com.miroir.core.CameraLayout) found : null;
        // Without the bubble module: the camera alone, full frame, and nothing over the screen
        if (l == null && m != INSTEAD) return;
        boolean two = haveCamera2 && l != null;
        float[][] r = l != null ? l.place(m, layout, two, cw, ch, corner, size,
            upright(cameraRotation, cameraW, cameraH), upright(camera2Rotation, camera2W, camera2H))
            : new float[][]{{0, 0, cw, ch, 0}, null};
        fit(r[0][2] / r[0][3], cameraRotation, cameraW, cameraH, cameraMatrix);
        quad(cameraTex, mixed, r[0][0], r[0][1], r[0][2], r[0][3], round ? r[0][4] : 0);
        if (!two) return;
        fit(r[1][2] / r[1][3], camera2Rotation, camera2W, camera2H, camera2Matrix);
        quad(camera2Tex, mixed, r[1][0], r[1][1], r[1][2], r[1][3], round ? r[1][4] : 0);
    }

    /** The shape of a camera's picture once it stands up. */
    static float upright(int rotation, int w, int h) {
        return rotation % 180 == 0 ? w / (float) h : h / (float) w;
    }

    /** Turns a camera upright and crops it to fill a box of shape {@code boxAspect}, into {@link #mixed}. */
    private void fit(float boxAspect, int r, int camW, int camH, float[] cameraMatrix) {
        float aspect = upright(r, camW, camH);
        float sx = 1, sy = 1;
        if (aspect > boxAspect) sx = boxAspect / aspect; else sy = aspect / boxAspect;
        Matrix.setIdentityM(turn, 0);
        Matrix.translateM(turn, 0, .5f, .5f, 0);
        Matrix.rotateM(turn, 0, r, 0, 0, 1);
        // Cropped in the upright picture, before turning back to how the camera sees it
        Matrix.scaleM(turn, 0, sx, sy, 1);
        Matrix.translateM(turn, 0, -.5f, -.5f, 0);
        Matrix.multiplyMM(mixed, 0, cameraMatrix, 0, turn, 0);
    }
}
