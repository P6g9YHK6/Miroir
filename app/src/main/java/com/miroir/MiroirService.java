package com.miroir;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Display;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.BindException;
import java.net.ServerSocket;
import java.net.Socket;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.security.auth.x500.X500Principal;

public class MiroirService extends Service {

    private static final String CHANNEL_ID    = "ScreenStreamChannel";
    private static final int    NOTIFICATION_ID = 1;
    // Resend interval for an unchanged frame: keeps idle viewers connected and detects dead ones
    private static final long   FRAME_KEEPALIVE_MS = 2000;
    private static final long   SSE_PING_MS        = 5000;

    public static final String ACTION_START      = "ACTION_START";
    public static final String ACTION_STOP       = "ACTION_STOP";
    public static final String ACTION_STOPPED    = "com.miroir.ACTION_STOPPED";
    public static final String EXTRA_USER_STOP   = "EXTRA_USER_STOP";
    public static final String EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE";
    public static final String EXTRA_DATA        = "EXTRA_DATA";
    public static final String EXTRA_PORT        = "EXTRA_PORT";
    public static final String EXTRA_QUALITY     = "EXTRA_QUALITY";
    public static final String EXTRA_FPS         = "EXTRA_FPS";
    public static final String EXTRA_AUDIO       = "EXTRA_AUDIO";
    public static final String EXTRA_AUDIO_SR    = "EXTRA_AUDIO_SR";
    public static final String EXTRA_AUDIO_CH    = "EXTRA_AUDIO_CH";
    public static final String EXTRA_AUDIO_ENC   = "EXTRA_AUDIO_ENC";
    public static final String EXTRA_AUTH_MODE   = "EXTRA_AUTH_MODE";
    public static final String EXTRA_PIN         = "EXTRA_PIN";
    public static final String EXTRA_BASIC_USER  = "EXTRA_BASIC_USER";
    public static final String EXTRA_BASIC_PASS  = "EXTRA_BASIC_PASS";
    public static final String EXTRA_HTTPS       = "EXTRA_HTTPS";
    public static final String EXTRA_HTTPS_USER_CERT = "EXTRA_HTTPS_USER_CERT";
    public static final String EXTRA_KEEP_AWAKE  = "EXTRA_KEEP_AWAKE";

    public static final String EXTRA_MAX_WIDTH  = "EXTRA_MAX_WIDTH";
    public static final String EXTRA_MAX_HEIGHT = "EXTRA_MAX_HEIGHT";

    // Changed whenever the key spec changes, so existing installs get a new key
    private static final String HTTPS_KEY_ALIAS = "airscreen_https_key_v6";

    public enum AuthMode { NONE, PIN, BASIC }

    private static final AtomicInteger  jpegQuality     = new AtomicInteger(70);
    private static final AtomicInteger  targetFps       = new AtomicInteger(24);
    private static final AtomicBoolean  audioEnabled    = new AtomicBoolean(true);
    private static final AtomicBoolean  httpsEnabled    = new AtomicBoolean(false);
    private static final AtomicBoolean  httpsUserCert   = new AtomicBoolean(false);
    private static final AtomicInteger  audioSampleRate = new AtomicInteger(44100);
    private static final AtomicInteger  audioChannels   = new AtomicInteger(2);
    private static final AtomicInteger  audioEncoding   = new AtomicInteger(android.media.AudioFormat.ENCODING_PCM_16BIT);

    private static final AtomicInteger  maxWidth      = new AtomicInteger(1280);
    private static final AtomicInteger  maxHeight     = new AtomicInteger(720);

    private static final AtomicReference<AuthMode> authMode    = new AtomicReference<>(AuthMode.NONE);
    private static final AtomicReference<String>   requiredPin = new AtomicReference<>("");
    private static final AtomicReference<String>   basicUser   = new AtomicReference<>("");
    private static final AtomicReference<String>   basicPass   = new AtomicReference<>("");

    private static final AtomicReference<byte[]> latestFrame  = new AtomicReference<>(null);
    private static final AtomicInteger           streamWidth  = new AtomicInteger(0);
    private static final AtomicInteger           streamHeight = new AtomicInteger(0);
    private static final AtomicInteger           sessionId    = new AtomicInteger(0);
    private static final AtomicInteger           framesEncoded = new AtomicInteger(0);

    private final Object                             frameLock    = new Object();
    private final CopyOnWriteArrayList<OutputStream> videoClients = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<OutputStream> sseClients   = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<OutputStream> audioClients = new CopyOnWriteArrayList<>();
    private final AtomicBoolean                      rebuilding   = new AtomicBoolean(false);

    private MediaProjection mediaProjection;
    private VirtualDisplay  virtualDisplay;
    private ImageReader     imageReader;
    private HandlerThread   imageThread;
    private Handler         imageHandler;
    private AudioRecord     audioRecord;
    private Thread          audioThread;
    private ServerSocket    serverSocket;
    private Thread          serverThread;
    private volatile boolean running = false;
    // Lets a newly created MainActivity see that a stream is already running
    private static volatile boolean streamActive = false;
    private volatile int    currentAudioBits = 16;

    private int    capWidth, capHeight, capDpi;
    private int    savedResultCode;
    private Intent savedData;
    private int    savedPort = 8080;

    // Encoder state (imageHandler thread only). The newest image waits here until a
    // frame is due and a viewer is connected.
    private Image                 pendingImage;
    private int                   pendingW, pendingH;
    private long                  lastEncodeMs;
    private boolean               encodeScheduled;
    private Bitmap                encodeBmp, cropBmp;
    private android.graphics.Canvas cropCanvas;
    private final ByteArrayOutputStream jpegOut = new ByteArrayOutputStream(256 * 1024);
    private final Runnable        encodeTask = () -> { encodeScheduled = false; encodePending(); };

    private ExecutorService     rebuildExecutor;
    private ExecutorService     captureExecutor;
    private final AtomicBoolean rebuildPending = new AtomicBoolean(false);
    private volatile int        lastKnownW = 0, lastKnownH = 0;
    private DisplayManager      displayManager;
    private PowerManager.WakeLock wakeLock;

    // Android can send the change event just before a rotation or fold takes effect,
    // with no second event after it, so the size is read again a little later
    private final Runnable displayRecheck = this::checkDisplaySize;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {}
        @Override public void onDisplayRemoved(int id) {}
        @Override
        public void onDisplayChanged(int displayId) {
            if (displayId != Display.DEFAULT_DISPLAY || !running) return;
            checkDisplaySize();
            Handler h = imageHandler;
            if (h != null) {
                h.removeCallbacks(displayRecheck);
                h.postDelayed(displayRecheck, 300);
                h.postDelayed(displayRecheck, 1500);
            }
        }
    };

    /** Runs on imageHandler. Starts a rebuild if the display size differs from the one
     *  the capture was built for. lastKnownW/H only move when a rebuild starts, so a
     *  change that lands during a rebuild is caught by the check safeRebuild ends with. */
    private void checkDisplaySize() {
        if (!running) return;
        try {
            Display d = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
            if (d == null) {
                ErrorReporter.get().warn(ErrorReporter.Source.DISPLAY_CHANGE,
                    "onDisplayChanged: getDisplay returned null");
                return;
            }
            DisplayMetrics m = new DisplayMetrics();
            d.getRealMetrics(m);
            int w = m.widthPixels, h = m.heightPixels;
            if (w == lastKnownW && h == lastKnownH) return;
            if (w <= 0 || h <= 0) {
                ErrorReporter.get().warn(ErrorReporter.Source.DISPLAY_CHANGE,
                    "Invalid display metrics: " + w + "x" + h);
                return;
            }
            if (rebuildPending.compareAndSet(false, true)) {
                lastKnownW = w;
                lastKnownH = h;
                ErrorReporter.get().info(ErrorReporter.Source.DISPLAY_CHANGE,
                    "Display changed to " + w + "x" + h);
                rebuildExecutor.submit(() -> safeRebuild(w, h));
            }
        } catch (Exception e) {
            ErrorReporter.get().error(ErrorReporter.Source.DISPLAY_CHANGE,
                "onDisplayChanged error: " + e.getMessage(), e);
        }
    }

    public static void setJpegQuality(int q)        { jpegQuality.set(q); }
    public static void setTargetFps(int fps)        { targetFps.set(fps); }
    public static void setAudioEnabled(boolean on)  { audioEnabled.set(on); }
    public static void setHttpsEnabled(boolean on)  { httpsEnabled.set(on); }
    public static boolean isStreamActive()          { return streamActive; }
    public static boolean isHttpsEnabled()          { return httpsEnabled.get(); }
    public static void setAudioSampleRate(int sr)   { audioSampleRate.set(sr); }
    public static void setAudioChannels(int ch)     { audioChannels.set(ch); }
    public static void setAudioEncoding(int enc)    { audioEncoding.set(enc); }
    public static void setAuthMode(AuthMode mode)   { authMode.set(mode != null ? mode : AuthMode.NONE); }
    public static void setRequiredPin(String pin)   { requiredPin.set(pin != null ? pin : ""); }
    public static void setBasicCredentials(String user, String pass) {
        basicUser.set(user != null ? user : "");
        basicPass.set(pass != null ? pass : "");
    }

    private static AuthMode parseAuthMode(String s) {
        try { return AuthMode.valueOf(s); } catch (Exception e) { return AuthMode.NONE; }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ErrorReporter.get().init(this);
        ErrorReporter.get().setSsePusher(this::pushSseEvent);
        createNotificationChannel();
        displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        captureExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "CaptureStart");
            t.setDaemon(true);
            return t;
        });
        rebuildExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "DisplayRebuild");
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {

        String action = (intent != null) ? intent.getAction() : null;

        if (ACTION_STOP.equals(action)) {
            stopCapture();
            // Also reached from the notification's Stop button
            sendBroadcast(new Intent(ACTION_STOPPED).setPackage(getPackageName())
                .putExtra(EXTRA_USER_STOP, true));
            stopSelf();
            return START_NOT_STICKY;
        }

        startForeground(NOTIFICATION_ID, buildNotification(savedPort > 0 ? savedPort : 8080));

        if (intent == null) {
            ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "onStartCommand received null intent");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            savedResultCode = intent.getIntExtra(EXTRA_RESULT_CODE, android.app.Activity.RESULT_CANCELED);
            savedData       = intent.getParcelableExtra(EXTRA_DATA);
            savedPort       = intent.getIntExtra(EXTRA_PORT, 8080);
            if (savedResultCode == android.app.Activity.RESULT_CANCELED || savedData == null) {
                ErrorReporter.get().error(ErrorReporter.Source.PERMISSION,
                    "Screen capture permission was denied or the system did not return a valid token.");
                stopSelf();
                return START_NOT_STICKY;
            }
            jpegQuality.set(intent.getIntExtra(EXTRA_QUALITY, 70));
            targetFps.set(intent.getIntExtra(EXTRA_FPS, 24));
            audioEnabled.set(intent.getBooleanExtra(EXTRA_AUDIO, true));
            httpsEnabled.set(intent.getBooleanExtra(EXTRA_HTTPS, false));
            httpsUserCert.set(intent.getBooleanExtra(EXTRA_HTTPS_USER_CERT, false));
            audioSampleRate.set(intent.getIntExtra(EXTRA_AUDIO_SR, 44100));
            audioChannels.set(intent.getIntExtra(EXTRA_AUDIO_CH, 2));
            audioEncoding.set(intent.getIntExtra(EXTRA_AUDIO_ENC, android.media.AudioFormat.ENCODING_PCM_16BIT));
            setAuthMode(parseAuthMode(intent.getStringExtra(EXTRA_AUTH_MODE)));
            setRequiredPin(intent.getStringExtra(EXTRA_PIN));
            setBasicCredentials(intent.getStringExtra(EXTRA_BASIC_USER), intent.getStringExtra(EXTRA_BASIC_PASS));

            final boolean keepAwake = intent.getBooleanExtra(EXTRA_KEEP_AWAKE, true);
            final int     resultCode = savedResultCode;
            final Intent  data       = savedData;
            final int     port       = savedPort;

            maxWidth.set(intent.getIntExtra(EXTRA_MAX_WIDTH, 1280));
            maxHeight.set(intent.getIntExtra(EXTRA_MAX_HEIGHT, 720));

            startForeground(NOTIFICATION_ID, buildNotification(savedPort));

            // One start at a time, each with its own token: overlapping starts make the
            // system kill the older projection
            captureExecutor.execute(() -> startCapture(port, resultCode, data, keepAwake));
        } else {
            ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "Unknown action: " + action);
        }
        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void startCapture(int port, int resultCode, Intent data, boolean keepAwake) {
        if (running || mediaProjection != null) {
            ErrorReporter.get().info(ErrorReporter.Source.SCREEN_CAPTURE,
                "New capture grant received, replacing the running session");
            stopCapture();
        }
        if (keepAwake) acquireWakeLock();
        running = true;
        streamActive = true;
        int sid = sessionId.incrementAndGet();
        encodeScheduled = false;
        lastEncodeMs    = 0;

        try {
            imageThread = new HandlerThread("ImageCapture");
            imageThread.start();
            imageHandler = new Handler(imageThread.getLooper());
        } catch (Exception e) {
            ErrorReporter.get().fatal(ErrorReporter.Source.SYSTEM,
                "Failed to start image handler thread", e);
            running = false;
            streamActive = false;
            stopSelf();
            return;
        }

        try {
            MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            if (mpm == null) throw new IllegalStateException("MediaProjectionManager unavailable");
            mediaProjection = mpm.getMediaProjection(resultCode, data);
            if (mediaProjection == null) throw new IllegalStateException("getMediaProjection returned null");
            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() {
                    ErrorReporter.get().warn(ErrorReporter.Source.SCREEN_CAPTURE,
                        "MediaProjection stopped by system");
                    stopCapture();
                    sendBroadcast(new Intent(ACTION_STOPPED).setPackage(getPackageName()));
                    stopSelf();
                }
            }, imageHandler);
        } catch (Exception e) {
            ErrorReporter.get().fatal(ErrorReporter.Source.SCREEN_CAPTURE,
                "Failed to acquire MediaProjection: " + e.getMessage(), e);
            running = false;
            streamActive = false;
            stopSelf();
            return;
        }

        displayManager.registerDisplayListener(displayListener, imageHandler);

        try {
            buildImageReader();
        } catch (Exception e) {
            ErrorReporter.get().fatal(ErrorReporter.Source.SCREEN_CAPTURE,
                "Failed to build ImageReader: " + e.getMessage(), e);
            stopCapture(); stopSelf(); return;
        }

        try {
            buildVirtualDisplay();
        } catch (Exception e) {
            ErrorReporter.get().fatal(ErrorReporter.Source.VIRTUAL_DISPLAY,
                "Failed to create VirtualDisplay: " + e.getMessage(), e);
            stopCapture(); stopSelf(); return;
        }

        try {
            if (serverSocket == null || serverSocket.isClosed()) startHttpServer(port);
        } catch (Exception e) {
            ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER,
                "HTTP server failed to start on port " + port + ": " + e.getMessage(), e);
        }

        if (audioEnabled.get() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startAudioCapture();
        } else if (audioEnabled.get()) {
            ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE,
                "Audio requires Android 10+ (current API=" + Build.VERSION.SDK_INT + ")");
        }

        pushSseEvent("{\"type\":\"session\",\"id\":" + sid + ",\"w\":" + capWidth + ",\"h\":" + capHeight + "}");
        ErrorReporter.get().info(ErrorReporter.Source.SCREEN_CAPTURE,
            "Session " + sid + ": " + capWidth + "x" + capHeight + " @" + targetFps.get() + "fps");
    }

    private void safeRebuild(int newRawW, int newRawH) {
        try {
            if (!running) return;
            rebuilding.set(true);

            if (imageHandler != null) {
                CountDownLatch latch = new CountDownLatch(1);
                imageHandler.post(() -> { dropPendingImage(); latch.countDown(); });
                if (!latch.await(500, TimeUnit.MILLISECONDS)) {
                    ErrorReporter.get().warn(ErrorReporter.Source.DISPLAY_CHANGE,
                        "imageHandler drain timed out");
                }
            }

            int[] size = computeCapSize(newRawW, newRawH);
            int newW = size[0], newH = size[1];
            if (newW <= 0 || newH <= 0) {
                ErrorReporter.get().warn(ErrorReporter.Source.DISPLAY_CHANGE,
                    "Invalid computed size " + newW + "x" + newH + ", skipping rebuild");
                return;
            }
            if (newW == capWidth && newH == capHeight) {
                pushSseEvent("{\"type\":\"orient\",\"w\":" + capWidth + ",\"h\":" + capHeight + "}");
                return;
            }

            TimeUnit.MILLISECONDS.sleep(150);
            if (!running) return;

            if (virtualDisplay != null) {
                try { virtualDisplay.setSurface(null); }
                catch (Exception ignored) {}
            }
            if (imageReader != null) {
                try {
                    imageReader.setOnImageAvailableListener(null, null);
                    imageReader.close();
                } catch (Exception e) {
                    ErrorReporter.get().warn(ErrorReporter.Source.SCREEN_CAPTURE,
                        "Error closing ImageReader: " + e.getMessage(), e);
                } finally {
                    imageReader = null;
                }
            }

            Display display = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
            if (display == null) {
                ErrorReporter.get().warn(ErrorReporter.Source.DISPLAY_CHANGE, "Display unavailable during rebuild");
                return;
            }
            DisplayMetrics dm = new DisplayMetrics();
            display.getRealMetrics(dm);
            capDpi    = dm.densityDpi;
            capWidth  = newW;
            capHeight = newH;
            streamWidth.set(capWidth);
            streamHeight.set(capHeight);

            final int lW   = capWidth;
            final int lH   = capHeight;
            final int lDpi = capDpi;

            imageReader = createImageReader(lW, lH);
            latestFrame.set(null); // old size/orientation

            if (virtualDisplay != null) {
                try {
                    virtualDisplay.resize(lW, lH, lDpi);
                    virtualDisplay.setSurface(imageReader.getSurface());
                    pushSseEvent("{\"type\":\"orient\",\"w\":" + lW + ",\"h\":" + lH + "}");
                    ErrorReporter.get().info(ErrorReporter.Source.DISPLAY_CHANGE, "Rebuild done: " + lW + "x" + lH);
                } catch (SecurityException se) {
                    ErrorReporter.get().warn(ErrorReporter.Source.VIRTUAL_DISPLAY,
                        "MediaProjection token expired on display change, stopping capture");
                    stopCapture();
                    stopSelf();
                } catch (Exception e) {
                    ErrorReporter.get().error(ErrorReporter.Source.VIRTUAL_DISPLAY,
                        "VirtualDisplay.resize failed: " + e.getMessage(), e);
                    stopCapture();
                    stopSelf();
                }
            } else {
                ErrorReporter.get().warn(ErrorReporter.Source.VIRTUAL_DISPLAY,
                    "No VirtualDisplay available for rebuild, stopping capture");
                stopCapture();
                stopSelf();
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ErrorReporter.get().warn(ErrorReporter.Source.DISPLAY_CHANGE, "safeRebuild interrupted");
        } catch (Exception e) {
            ErrorReporter.get().error(ErrorReporter.Source.DISPLAY_CHANGE,
                "safeRebuild unexpected error: " + e.getMessage(), e);
        } finally {
            rebuildPending.set(false);
            rebuilding.set(false);
            // The display may have changed again while this rebuild ran
            Handler h = imageHandler;
            if (running && h != null) h.post(displayRecheck);
        }
    }
    private void buildImageReader() {
        Display display = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null) throw new IllegalStateException("Default display unavailable");
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);
        if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) {
            throw new IllegalStateException("Invalid display metrics: "
                + metrics.widthPixels + "x" + metrics.heightPixels);
        }
        lastKnownW = metrics.widthPixels;
        lastKnownH = metrics.heightPixels;
        buildImageReaderAtSize(lastKnownW, lastKnownH);
    }

    private void buildImageReaderAtSize(int rawW, int rawH) {
        if (rawW <= 0 || rawH <= 0) throw new IllegalArgumentException("Invalid size: " + rawW + "x" + rawH);
        Display display = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null) throw new IllegalStateException("Default display unavailable");
        DisplayMetrics dm = new DisplayMetrics();
        display.getRealMetrics(dm);
        capDpi = dm.densityDpi;

        int[] size = computeCapSize(rawW, rawH);
        capWidth  = size[0];
        capHeight = size[1];
        if (capWidth <= 0 || capHeight <= 0) {
            throw new IllegalStateException("Computed invalid cap size: " + capWidth + "x" + capHeight);
        }

        streamWidth.set(capWidth);
        streamHeight.set(capHeight);
        imageReader = createImageReader(capWidth, capHeight);

        ErrorReporter.get().info(ErrorReporter.Source.SCREEN_CAPTURE,
            "ImageReader: " + capWidth + "x" + capHeight + " dpi=" + capDpi);
    }

    /** Fits the display size within maxWidth x maxHeight, keeping orientation and even dimensions. */
    static int[] computeCapSize(int rawW, int rawH, int maxW, int maxH) {
        int longEdge  = Math.max(rawW, rawH);
        int shortEdge = Math.min(rawW, rawH);
        if (longEdge > maxW) {
            float scale = (float) maxW / longEdge;
            longEdge  = maxW;
            shortEdge = Math.round(shortEdge * scale);
        }
        if (shortEdge > maxH) {
            float scale = (float) maxH / shortEdge;
            shortEdge = maxH;
            longEdge  = Math.round(longEdge * scale);
        }
        boolean landscape = rawW >= rawH;
        return new int[]{ (landscape ? longEdge : shortEdge) & ~1, (landscape ? shortEdge : longEdge) & ~1 };
    }

    private static int[] computeCapSize(int rawW, int rawH) {
        return computeCapSize(rawW, rawH, maxWidth.get(), maxHeight.get());
    }

    private ImageReader createImageReader(int w, int h) {
        ImageReader reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(r -> onImageAvailable(r, w, h), imageHandler);
        return reader;
    }

    /** Runs on imageHandler. Keeps only the newest image and hands off to the encoder. */
    private void onImageAvailable(ImageReader reader, int w, int h) {
        if (!running || rebuilding.get()) return;
        // Free the held image first: acquireLatestImage() needs the slot (maxImages=2)
        dropPendingImage();
        try {
            Image image = reader.acquireLatestImage();
            if (image == null) return;
            pendingImage = image;
            pendingW = w;
            pendingH = h;
            // No viewer yet: drop the cached JPEG so the next viewer doesn't start on a stale frame
            if (videoClients.isEmpty()) latestFrame.set(null);
        } catch (IllegalStateException ise) {
            ErrorReporter.get().info(ErrorReporter.Source.SCREEN_CAPTURE, "ImageReader closed during frame");
            return;
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE, "Frame acquire error: " + e.getMessage(), e);
            return;
        }
        encodePending();
    }

    /** Runs on imageHandler. Encodes the held image if a viewer is connected and the
     *  frame interval has passed, otherwise schedules itself for when it will be due. */
    private void encodePending() {
        if (pendingImage == null || videoClients.isEmpty() || !running) return;
        long now  = android.os.SystemClock.uptimeMillis();
        long wait = lastEncodeMs + 1000L / Math.max(1, targetFps.get()) - now;
        if (wait > 0) {
            if (!encodeScheduled && imageHandler != null) {
                encodeScheduled = true;
                imageHandler.postDelayed(encodeTask, wait);
            }
            return;
        }
        Image image = pendingImage;
        pendingImage = null;
        lastEncodeMs = now;
        byte[] jpeg = imageToJpeg(image, pendingW, pendingH);
        if (jpeg != null) publishFrame(jpeg);
    }

    /** Runs on imageHandler. If there's no frame at all yet, a fully static screen would
     *  never produce one (no status bar clock or recording chip ticking on older Android):
     *  re-attaching the surface makes the system render a fresh frame. */
    private void encodePendingOrRequestFrame() {
        encodePending();
        if (pendingImage != null || latestFrame.get() != null || rebuilding.get()) return;
        VirtualDisplay vd = virtualDisplay;
        ImageReader reader = imageReader;
        if (vd == null || reader == null) return;
        try {
            vd.setSurface(null);
            vd.setSurface(reader.getSurface());
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.VIRTUAL_DISPLAY,
                "Couldn't request a first frame: " + e.getMessage());
        }
    }

    private void dropPendingImage() {
        if (pendingImage != null) {
            try { pendingImage.close(); } catch (Exception ignored) {}
            pendingImage = null;
        }
    }

    private void publishFrame(byte[] jpeg) {
        framesEncoded.incrementAndGet();
        synchronized (frameLock) {
            latestFrame.set(jpeg);
            frameLock.notifyAll();
        }
    }

    private void buildVirtualDisplay() {
        if (mediaProjection == null) throw new IllegalStateException("MediaProjection is null");
        if (imageReader == null)     throw new IllegalStateException("ImageReader is null");
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "Miroir", capWidth, capHeight, capDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.getSurface(), null, imageHandler
        );
        if (virtualDisplay == null) throw new IllegalStateException("createVirtualDisplay returned null");
    }

    /** Runs on imageHandler. Always closes {@code image}. */
    private byte[] imageToJpeg(Image image, int imgWidth, int imgHeight) {
        try {
            Image.Plane[] planes = image.getPlanes();
            if (planes == null || planes.length == 0) {
                ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE, "Image has no planes");
                return null;
            }
            int pixelStride = planes[0].getPixelStride();
            int rowStride   = planes[0].getRowStride();
            if (pixelStride <= 0 || rowStride <= 0) {
                ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE,
                    "Invalid stride: pixel=" + pixelStride + " row=" + rowStride);
                return null;
            }
            int rowPadding = rowStride - pixelStride * imgWidth;
            int bmpWidth   = imgWidth + (rowPadding > 0 ? rowPadding / pixelStride : 0);

            // Bitmaps are reused and only reallocated when the size changes
            if (encodeBmp == null || encodeBmp.getWidth() != bmpWidth || encodeBmp.getHeight() != imgHeight) {
                encodeBmp = Bitmap.createBitmap(bmpWidth, imgHeight, Bitmap.Config.ARGB_8888);
            }
            ByteBuffer srcBuf = planes[0].getBuffer();
            srcBuf.rewind();
            encodeBmp.copyPixelsFromBuffer(srcBuf);
            image.close();

            Bitmap out = encodeBmp;
            if (bmpWidth != imgWidth) {
                if (cropBmp == null || cropBmp.getWidth() != imgWidth || cropBmp.getHeight() != imgHeight) {
                    cropBmp    = Bitmap.createBitmap(imgWidth, imgHeight, Bitmap.Config.ARGB_8888);
                    cropCanvas = new android.graphics.Canvas(cropBmp);
                }
                cropCanvas.drawBitmap(encodeBmp, 0, 0, null);
                out = cropBmp;
            }

            jpegOut.reset();
            if (!out.compress(Bitmap.CompressFormat.JPEG, jpegQuality.get(), jpegOut)) {
                ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE, "Bitmap.compress returned false");
                return null;
            }
            return jpegOut.toByteArray();

        } catch (OutOfMemoryError oom) {
            ErrorReporter.get().error(ErrorReporter.Source.IMAGE_ENCODE,
                "Out of memory encoding frame, reduce quality or resolution");
            return null;
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE,
                "JPEG encode failed: " + e.getMessage(), e);
            return null;
        } finally {
            try { image.close(); } catch (Exception ignored) {}
        }
    }
    private void stopCapture() {
        // Capture thread/handler refs upfront so concurrent stopCapture() calls
        // (from onStartCommand, MediaProjection.Callback, startCapture, onDestroy)
        // don't race on nulling the fields.
        final Handler localImageHandler = imageHandler;
        final HandlerThread localImageThread = imageThread;

        running = false;
        streamActive = false;
        rebuildPending.set(false);

        try { displayManager.unregisterDisplayListener(displayListener); }
        catch (Exception ignored) {}

        if (audioThread != null)         { audioThread.interrupt();         audioThread = null; }
        if (audioRecord != null) {
            try { audioRecord.stop();    } catch (Exception ignored) {}
            try { audioRecord.release(); } catch (Exception ignored) {}
            audioRecord = null;
        }

        for (OutputStream os : videoClients) { try { os.close(); } catch (IOException ignored) {} }
        for (OutputStream os : sseClients)   { try { os.close(); } catch (IOException ignored) {} }
        for (OutputStream os : audioClients) { try { os.close(); } catch (IOException ignored) {} }
        videoClients.clear(); sseClients.clear(); audioClients.clear();

        if (virtualDisplay != null) {
            try { virtualDisplay.setSurface(null); virtualDisplay.release(); }
            catch (Exception ignored) {}
            virtualDisplay = null;
        }
        if (imageReader != null) {
            try { imageReader.setOnImageAvailableListener(null, null); imageReader.close(); }
            catch (Exception ignored) {}
            imageReader = null;
        }
        if (mediaProjection != null) {
            try { mediaProjection.stop(); } catch (Exception ignored) {}
            mediaProjection = null;
        }
        if (localImageHandler != null) {
            localImageHandler.removeCallbacks(encodeTask);
            localImageHandler.post(this::dropPendingImage);
        }
        synchronized (frameLock) { frameLock.notifyAll(); }
        if (localImageThread != null) {
            localImageThread.quitSafely();
            imageThread = null;
            imageHandler = null;
        }
        latestFrame.set(null);

        // Closed so the next start reopens it with the current HTTP/HTTPS setting
        if (serverThread != null) { serverThread.interrupt(); serverThread = null; }
        if (serverSocket != null) {
            try { serverSocket.close(); } catch (IOException ignored) {}
            serverSocket = null;
        }

        releaseWakeLock();
    }

    private void acquireWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) return;
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            // Deprecated, but FLAG_KEEP_SCREEN_ON needs a visible activity and streaming runs without one
            @SuppressWarnings("deprecation")
            PowerManager.WakeLock lock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE,
                "ScreenStream:keepAwake");
            lock.setReferenceCounted(false);
            lock.acquire();
            wakeLock = lock;
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "Failed to acquire wake lock: " + e.getMessage());
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null) {
            try { if (wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) {}
            wakeLock = null;
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.Q)
    private void startAudioCapture() {
        if (!running) return;
        try {
            int sr    = audioSampleRate.get();
            int ch    = audioChannels.get();
            int enc   = audioEncoding.get();
            int chCfg = (ch == 1) ? AudioFormat.CHANNEL_IN_MONO : AudioFormat.CHANNEL_IN_STEREO;

            int minBuf = AudioRecord.getMinBufferSize(sr, chCfg, enc);
            if (minBuf <= 0) {
                ErrorReporter.get().warn(ErrorReporter.Source.AUDIO_CAPTURE,
                    "Requested encoding " + enc + " not supported at sr=" + sr + ", falling back to PCM_16BIT");
                enc = AudioFormat.ENCODING_PCM_16BIT;
                audioEncoding.set(enc);
                minBuf = AudioRecord.getMinBufferSize(sr, chCfg, enc);
            }
            if (minBuf <= 0) {
                ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE,
                    "AudioRecord.getMinBufferSize failed for sr=" + sr + " ch=" + ch);
                return;
            }
            if (mediaProjection == null) {
                ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE,
                    "Cannot start audio: MediaProjection is null");
                return;
            }

            final int bitsPerSample = (enc == AudioFormat.ENCODING_PCM_8BIT) ? 8
                : (enc == AudioFormat.ENCODING_PCM_FLOAT) ? 32 : 16;

            AudioPlaybackCaptureConfiguration config =
                new AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                    .addMatchingUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(android.media.AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(android.media.AudioAttributes.USAGE_UNKNOWN)
                    .build();

            audioRecord = new AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(config)
                .setAudioFormat(new AudioFormat.Builder()
                    .setEncoding(enc)
                    .setSampleRate(sr)
                    .setChannelMask(chCfg)
                    .build())
                .setBufferSizeInBytes(minBuf * 16)
                .build();

            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE,
                    "AudioRecord init failed (state=" + audioRecord.getState() + ", sr=" + sr + ", enc=" + enc + ")");
                audioRecord.release();
                audioRecord = null;
                return;
            }

            try {
                audioRecord.startRecording();
            } catch (IllegalStateException e) {
                ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE,
                    "AudioRecord.startRecording failed: " + e.getMessage(), e);
                audioRecord.release();
                audioRecord = null;
                return;
            }

            final int finalReadUnit  = minBuf;
            final int finalSr        = sr;
            final int finalCh        = ch;
            final int finalEnc       = enc;
            final AtomicInteger consecutiveErrors = new AtomicInteger(0);

            currentAudioBits = bitsPerSample;

            // Own reference: other threads null the field on stop
            final AudioRecord rec = audioRecord;
            audioThread = new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
                byte[] buf = new byte[finalReadUnit];
                while (running && !Thread.currentThread().isInterrupted()) {
                    if (!audioEnabled.get()) {
                        try { rec.stop(); } catch (Exception ignored) {}
                        while (running && !audioEnabled.get() && !Thread.currentThread().isInterrupted()) {
                            try { Thread.sleep(50); } catch (InterruptedException e) { return; }
                        }
                        if (!running) break;
                        boolean started = false;
                        for (int retry = 0; retry < 3 && !started && running; retry++) {
                            try {
                                rec.startRecording();
                                started = true;
                            } catch (Exception e) {
                                ErrorReporter.get().warn(ErrorReporter.Source.AUDIO_CAPTURE,
                                    "AudioRecord startRecording retry " + (retry + 1) + " failed: " + e.getMessage());
                                try { Thread.sleep(100); } catch (InterruptedException ignored) {}
                            }
                        }
                        if (!started) {
                            ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE,
                                "Failed to restart audio recording after 3 retries");
                            break;
                        }
                        continue;
                    }
                    if (audioSampleRate.get() != finalSr || audioChannels.get() != finalCh
                            || audioEncoding.get() != finalEnc) {
                        ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE, "Audio config changed");
                        if (imageHandler != null) imageHandler.post(this::restartAudioCapture);
                        break;
                    }
                    int read = rec.read(buf, 0, finalReadUnit);
                    if (read < 0) {
                        String errName;
                        switch (read) {
                            case AudioRecord.ERROR_INVALID_OPERATION: errName = "ERROR_INVALID_OPERATION"; break;
                            case AudioRecord.ERROR_BAD_VALUE:         errName = "ERROR_BAD_VALUE";         break;
                            case AudioRecord.ERROR_DEAD_OBJECT:       errName = "ERROR_DEAD_OBJECT";       break;
                            default:                                  errName = "error " + read;
                        }
                        int errs = consecutiveErrors.incrementAndGet();
                        if (errs <= 3) {
                            ErrorReporter.get().warn(ErrorReporter.Source.AUDIO_CAPTURE,
                                "AudioRecord.read: " + errName + " (consecutive=" + errs + ")");
                        }
                        if (errs >= 10) {
                            ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE,
                                "AudioRecord.read failed 10 consecutive times, stopping audio");
                            break;
                        }
                        continue;
                    }
                    consecutiveErrors.set(0);
                    if (read > 0 && !audioClients.isEmpty()) {
                        for (OutputStream os : audioClients) {
                            try { os.write(buf, 0, read); os.flush(); }
                            catch (IOException e) {
                                audioClients.remove(os);
                                try { os.close(); } catch (IOException ignored) {}
                            }
                        }
                    }
                }
            }, "AudioCapture");
            audioThread.setDaemon(true);
            audioThread.start();
            ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE,
                "Audio: sr=" + sr + " ch=" + ch + " enc=" + enc + " bits=" + bitsPerSample);

        } catch (SecurityException se) {
            ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE,
                "RECORD_AUDIO permission denied: " + se.getMessage(), se);
        } catch (Exception e) {
            if (!running) return; // session ended while audio was still starting
            ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE,
                "Audio setup failed: " + e.getMessage(), e);
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.Q)
    private void restartAudioCapture() {
        if (audioThread != null) { audioThread.interrupt(); audioThread = null; }
        if (audioRecord != null) {
            try { audioRecord.stop(); audioRecord.release(); } catch (Exception ignored) {}
            audioRecord = null;
        }
        startAudioCapture();
    }

    private void ensureHttpsKeyExists() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);

        // Remove keys left under older aliases
        try {
            java.util.Enumeration<String> aliases = ks.aliases();
            while (aliases.hasMoreElements()) {
                String alias = aliases.nextElement();
                if (alias.startsWith("airscreen_https_key") && !alias.equals(HTTPS_KEY_ALIAS)) {
                    ks.deleteEntry(alias);
                }
            }
        } catch (GeneralSecurityException ignored) {}

        if (ks.containsAlias(HTTPS_KEY_ALIAS)) return;

        Calendar notBefore = Calendar.getInstance();
        Calendar notAfter  = Calendar.getInstance();
        notAfter.add(Calendar.YEAR, 30);

        KeyPairGenerator kpg = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore");
        kpg.initialize(new KeyGenParameterSpec.Builder(HTTPS_KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(2048)
            // Conscrypt hashes the TLS transcript itself and signs it raw (NONEwithRSA)
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
            // PKCS1 only: allowing PSS makes the self-signed cert use RSASSA-PSS, which some clients reject
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            // Conscrypt's raw RSA signing goes through Cipher RSA/ECB/NoPadding
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE,
                KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1)
            .setCertificateSubject(new X500Principal("CN=Miroir self-signed"))
            .setCertificateSerialNumber(BigInteger.ONE)
            .setCertificateNotBefore(notBefore.getTime())
            .setCertificateNotAfter(notAfter.getTime())
            .build());
        kpg.generateKeyPair();
    }

    private ServerSocket buildSslServerSocket(int port) throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, null);
        return buildSslServerSocket(port, kmf.getKeyManagers(), HTTPS_KEY_ALIAS);
    }

    /** TLS listener serving the user's imported certificate. */
    private ServerSocket buildUserCertServerSocket(int port) throws GeneralSecurityException, IOException {
        return buildSslServerSocket(port, UserCertificate.keyManagers(this), UserCertificate.alias(this));
    }

    private static ServerSocket buildSslServerSocket(int port, KeyManager[] managers, String alias)
            throws GeneralSecurityException, IOException {
        // The default key manager may pick another alias in the store, so force ours
        for (int i = 0; i < managers.length; i++) {
            if (managers[i] instanceof X509ExtendedKeyManager) {
                managers[i] = new FixedAliasKeyManager((X509ExtendedKeyManager) managers[i], alias);
            }
        }

        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(managers, null, null);
        return ((SSLServerSocketFactory) ctx.getServerSocketFactory()).createServerSocket(port);
    }

    /** Always serves the given alias. */
    private static class FixedAliasKeyManager extends X509ExtendedKeyManager {
        private final X509ExtendedKeyManager delegate;
        private final String alias;

        FixedAliasKeyManager(X509ExtendedKeyManager delegate, String alias) {
            this.delegate = delegate;
            this.alias = alias;
        }

        @Override public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) {
            return alias;
        }
        @Override public String chooseEngineServerAlias(String keyType, Principal[] issuers, SSLEngine engine) {
            return alias;
        }
        @Override public X509Certificate[] getCertificateChain(String alias) {
            return delegate.getCertificateChain(alias);
        }
        @Override public PrivateKey getPrivateKey(String alias) {
            return delegate.getPrivateKey(alias);
        }
        @Override public String[] getServerAliases(String keyType, Principal[] issuers) {
            return delegate.getServerAliases(keyType, issuers);
        }
        @Override public String chooseClientAlias(String[] keyTypes, Principal[] issuers, Socket socket) {
            return delegate.chooseClientAlias(keyTypes, issuers, socket);
        }
        @Override public String[] getClientAliases(String keyType, Principal[] issuers) {
            return delegate.getClientAliases(keyType, issuers);
        }
    }

    private void startHttpServer(int port) {
        serverThread = new Thread(() -> {
            boolean servingUserCert = false;
            try {
                if (httpsEnabled.get() && httpsUserCert.get()) {
                    try {
                        serverSocket = buildUserCertServerSocket(port);
                        servingUserCert = true;
                    } catch (Exception e) {
                        // Still serve HTTPS, with the self-signed certificate
                        ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER,
                            "Couldn't use your certificate (" + e.getMessage()
                                + "), falling back to the self-signed one", e);
                        ensureHttpsKeyExists();
                        serverSocket = buildSslServerSocket(port);
                    }
                } else if (httpsEnabled.get()) {
                    try {
                        ensureHttpsKeyExists();
                        serverSocket = buildSslServerSocket(port);
                    } catch (Exception e) {
                        // A broken or partial key makes setup fail: regenerate it once
                        ErrorReporter.get().warn(ErrorReporter.Source.HTTP_SERVER,
                            "HTTPS key/socket setup failed, regenerating: " + e.getMessage());
                        try {
                            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
                            ks.load(null);
                            ks.deleteEntry(HTTPS_KEY_ALIAS);
                        } catch (Exception ignored) {}
                        ensureHttpsKeyExists();
                        serverSocket = buildSslServerSocket(port);
                    }
                } else {
                    serverSocket = new ServerSocket(port);
                }
                // Local copy: stopCapture() closes and nulls the field from another thread
                ServerSocket socket = serverSocket;
                socket.setReuseAddress(true);
                ErrorReporter.get().info(ErrorReporter.Source.HTTP_SERVER,
                    (!httpsEnabled.get() ? "Listening on port "
                        : servingUserCert ? "Listening (HTTPS, your certificate) on port "
                        : "Listening (HTTPS) on port ") + port);
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        Socket client = socket.accept();
                        new Thread(() -> handleClient(client), "HttpClient").start();
                    } catch (IOException e) {
                        if (!socket.isClosed()) {
                            ErrorReporter.get().warn(ErrorReporter.Source.HTTP_SERVER,
                                "Accept error: " + e.getMessage());
                        } else break;
                    }
                }
            } catch (BindException be) {
                ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER,
                    bindFailureMessage(port, be.getMessage()), be);
                abortSession();
            } catch (GeneralSecurityException gse) {
                ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER,
                    "Failed to set up HTTPS certificate: " + gse.getMessage(), gse);
                abortSession();
            } catch (IOException e) {
                ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER,
                    "Server socket error: " + e.getMessage(), e);
                abortSession();
            } catch (Exception e) {
                // e.g. an unchecked ProviderException from AndroidKeyStore
                ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER,
                    "Unexpected HTTP server failure: " + e.getMessage(), e);
                abortSession();
            }
        }, "HttpServer");
        serverThread.setDaemon(true);
        serverThread.start();
    }

    /** The server couldn't start, so there is nothing to stream to: end the session
     *  rather than showing it as live. Not auto-restarted, it would fail the same way. */
    private void abortSession() {
        if (!running) return;
        stopCapture();
        sendBroadcast(new Intent(ACTION_STOPPED).setPackage(getPackageName())
            .putExtra(EXTRA_USER_STOP, true));
        stopSelf();
    }

    static String bindFailureMessage(int port, String exceptionMessage) {
        String msg = exceptionMessage != null ? exceptionMessage : "";
        String lower = msg.toLowerCase(Locale.ROOT);
        if (msg.contains("EACCES") || lower.contains("permission denied")) {
            return "Port " + port + " isn't allowed for apps on this device. Use a port of 1024 or above.";
        }
        if (msg.contains("EADDRINUSE") || lower.contains("address already in use")) {
            return "Port " + port + " is already in use by another app.";
        }
        return "Failed to bind port " + port + ": " + msg;
    }

    private void handleClient(Socket socket) {
        try {
            socket.setSoTimeout(5000);
            String request = readRequestHead(socket.getInputStream());
            if (request == null) { socket.close(); return; }
            String[] lines = request.split("\r\n");
            String[] parts = lines[0].split(" ");
            if (parts.length < 2) { sendHttpError(socket, 400, "Bad Request"); return; }
            String rawPath = parts[1];
            String path    = rawPath;
            String query   = "";
            int qIdx = rawPath.indexOf('?');
            if (qIdx >= 0) {
                path  = rawPath.substring(0, qIdx);
                query = rawPath.substring(qIdx + 1);
            }
            Map<String, String> headers = parseHeaders(lines);
            socket.setSoTimeout(0);

            if (!isAuthorized(query, headers)) {
                sendAuthChallenge(socket);
                return;
            }

            switch (path) {
                case "/stream": serveMjpegStream(socket); break;
                case "/audio":  serveAudioStream(socket); break;
                case "/events": serveSseStream(socket);   break;
                case "/ping":   servePing(socket);        break;
                default:        serveHtml(socket);        break;
            }
        } catch (java.net.SocketTimeoutException e) {
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK,
                "Client request timed out: " + socket.getRemoteSocketAddress());
            try { socket.close(); } catch (IOException ignored) {}
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "Client handler error: " + e.getMessage());
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    /** Reads up to the end of the headers (max 8 KiB); they can arrive over several reads. */
    static String readRequestHead(java.io.InputStream in) throws IOException {
        byte[] buf = new byte[8192];
        int len = 0;
        while (len < buf.length) {
            int n = in.read(buf, len, buf.length - len);
            if (n <= 0) break;
            int scanFrom = Math.max(0, len - 3);
            len += n;
            for (int i = scanFrom; i + 3 < len; i++) {
                if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n') {
                    return new String(buf, 0, len, StandardCharsets.UTF_8);
                }
            }
        }
        return len > 0 ? new String(buf, 0, len, StandardCharsets.UTF_8) : null;
    }

    static Map<String, String> parseHeaders(String[] requestLines) {
        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < requestLines.length; i++) {
            String line = requestLines[i];
            if (line.isEmpty()) break;
            int colon = line.indexOf(':');
            if (colon > 0) {
                headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                    line.substring(colon + 1).trim());
            }
        }
        return headers;
    }

    boolean isAuthorized(String query, Map<String, String> headers) {
        switch (authMode.get()) {
            case NONE:
                return true;
            case PIN: {
                String pin = requiredPin.get();
                return pin != null && !pin.isEmpty() && constantTimeEquals(extractQueryParam(query, "pin"), pin);
            }
            case BASIC: {
                if (basicUser.get().isEmpty() && basicPass.get().isEmpty()) return false;
                String authz = headers.get("authorization");
                if (authz == null || !authz.regionMatches(true, 0, "Basic ", 0, 6)) return false;
                try {
                    byte[] decoded = Base64.decode(authz.substring(6), Base64.DEFAULT);
                    String creds = new String(decoded, StandardCharsets.UTF_8);
                    int sep = creds.indexOf(':');
                    if (sep < 0) return false;
                    boolean userOk = constantTimeEquals(creds.substring(0, sep), basicUser.get());
                    boolean passOk = constantTimeEquals(creds.substring(sep + 1), basicPass.get());
                    return userOk & passOk;
                } catch (IllegalArgumentException e) {
                    return false;
                }
            }
            default:
                return true;
        }
    }

    private void sendAuthChallenge(Socket socket) {
        try {
            if (authMode.get() == AuthMode.BASIC) {
                String body = "<h1>401 Unauthorized</h1>";
                PrintStream ps = new PrintStream(socket.getOutputStream());
                ps.print("HTTP/1.1 401 Unauthorized\r\n");
                ps.print("WWW-Authenticate: Basic realm=\"Miroir\"\r\n");
                ps.print("Content-Type: text/html\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n");
                ps.print(body);
                ps.flush();
                socket.close();
            } else {
                sendHttpError(socket, 403, "Forbidden");
            }
        } catch (IOException ignored) {
            try { socket.close(); } catch (IOException ignore) {}
        }
    }

    static String extractQueryParam(String query, String key) {
        if (query == null || query.isEmpty()) return null;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            if (k.equals(key)) return eq >= 0 ? pair.substring(eq + 1) : "";
        }
        return null;
    }

    static boolean constantTimeEquals(String a, String b) {
        byte[] ab = (a != null ? a : "").getBytes(StandardCharsets.UTF_8);
        byte[] bb = (b != null ? b : "").getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(ab, bb);
    }

    private void sendHttpError(Socket socket, int code, String text) {
        try {
            String body = "<h1>" + code + " " + text + "</h1>";
            PrintStream ps = new PrintStream(socket.getOutputStream());
            ps.print("HTTP/1.1 " + code + " " + text + "\r\n");
            ps.print("Content-Type: text/html\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n");
            ps.print(body);
            ps.flush();
            socket.close();
        } catch (IOException ignored) {}
    }

    /** Empty reply the page times to show the round trip to the phone. */
    private void servePing(Socket socket) {
        try {
            OutputStream os = socket.getOutputStream();
            os.write(("HTTP/1.1 204 No Content\r\nCache-Control: no-store\r\n"
                + "Timing-Allow-Origin: *\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
        } catch (IOException ignored) {
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    /** One sender loop per viewer, so a slow viewer can't hold up the others. */
    private void serveMjpegStream(Socket socket) {
        OutputStream os = null;
        try {
            if (!running) { sendHttpError(socket, 503, "Stream not active"); return; }
            os = new BufferedOutputStream(socket.getOutputStream(), 64 * 1024);
            os.write(("HTTP/1.1 200 OK\r\n"
                + "Content-Type: multipart/x-mixed-replace; boundary=--frame\r\n"
                + "Cache-Control: no-cache\r\nAccess-Control-Allow-Origin: *\r\nConnection: keep-alive\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
            os.flush();
            videoClients.add(os);
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK,
                "Video client connected (total=" + videoClients.size() + ")");
            updateNotification();
            // Wake the encoder: it holds the newest image while nobody is watching
            Handler h = imageHandler;
            if (h != null) h.post(this::encodePendingOrRequestFrame);

            byte[] lastSent = null;
            while (running) {
                byte[] frame = awaitFrame(lastSent, FRAME_KEEPALIVE_MS);
                if (!running) break;
                if (frame == null) continue;
                os.write(("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: "
                    + frame.length + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                os.write(frame);
                os.write(CRLF);
                os.flush();
                lastSent = frame;
            }
        } catch (IOException e) {
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Video client disconnected");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "MJPEG stream error: " + e.getMessage(), e);
        } finally {
            if (os != null && videoClients.remove(os)) updateNotification();
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private static final byte[] CRLF = {'\r', '\n'};

    /** Blocks until a frame other than {@code lastSent} is available, or returns the
     *  current frame again after {@code timeoutMs} as a keepalive (null if none yet). */
    private byte[] awaitFrame(byte[] lastSent, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        synchronized (frameLock) {
            byte[] frame = latestFrame.get();
            while (running && (frame == null || frame == lastSent)) {
                long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (left <= 0) break;
                frameLock.wait(left);
                frame = latestFrame.get();
            }
            return frame;
        }
    }

    private void serveAudioStream(Socket socket) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                sendHttpError(socket, 501, "Audio requires Android 10+");
                return;
            }
            if (audioRecord == null) {
                // Audio is off for this session: say so instead of an open, silent connection
                sendHttpError(socket, 503, "Audio not enabled");
                return;
            }
            int sr   = audioSampleRate.get();
            int ch   = audioChannels.get();
            int bits = currentAudioBits;
            BufferedOutputStream bos = new BufferedOutputStream(socket.getOutputStream(), 65536);
            PrintStream ps = new PrintStream(bos);
            ps.print("HTTP/1.1 200 OK\r\n");
            ps.print("Content-Type: audio/raw\r\n");
            ps.print("X-Audio-SampleRate: " + sr + "\r\n");
            ps.print("X-Audio-Channels: "   + ch + "\r\n");
            ps.print("X-Audio-Bits: "       + bits + "\r\n");
            ps.print("Cache-Control: no-cache\r\nAccess-Control-Allow-Origin: *\r\nConnection: keep-alive\r\n\r\n");
            ps.flush();
            audioClients.add(bos);
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK,
                "Audio client connected sr=" + sr + " ch=" + ch + " (total=" + audioClients.size() + ")");
            drainUntilClosed(socket);
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK,
                "Audio stream setup error: " + e.getMessage(), e);
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private void serveSseStream(Socket socket) {
        OutputStream os = null;
        try {
            os = socket.getOutputStream();
            StringBuilder head = new StringBuilder()
                .append("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\n")
                .append("Access-Control-Allow-Origin: *\r\nConnection: keep-alive\r\n\r\n")
                .append("data:{\"type\":\"session\",\"id\":").append(sessionId.get())
                .append(",\"w\":").append(streamWidth.get()).append(",\"h\":").append(streamHeight.get()).append("}\n\n");
            for (ErrorReporter.AppError err : ErrorReporter.get().getRecentErrors()) {
                head.append("data:{\"type\":\"error\",\"error\":").append(err.toJson()).append("}\n\n");
            }
            synchronized (os) {
                os.write(head.toString().getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
            sseClients.add(os);
            // Heartbeat carrying the real fps: lets the viewer detect a dead connection, and
            // browsers don't report individual MJPEG frames
            int lastCount = framesEncoded.get();
            while (!socket.isClosed()) {
                Thread.sleep(SSE_PING_MS);
                int count = framesEncoded.get();
                float fps = (count - lastCount) * 1000f / SSE_PING_MS;
                lastCount = count;
                byte[] ping = String.format(Locale.ROOT, "data:{\"type\":\"ping\",\"fps\":%.1f}\n\n", fps)
                    .getBytes(StandardCharsets.UTF_8);
                synchronized (os) { os.write(ping); os.flush(); }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // client went away
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "SSE stream error: " + e.getMessage(), e);
        } finally {
            if (os != null) sseClients.remove(os);
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private void drainUntilClosed(Socket socket) {
        try {
            byte[] buf = new byte[256];
            while (socket.getInputStream().read(buf) != -1) { }
        } catch (Exception ignored) {}
    }

    private void pushSseEvent(String json) {
        if (sseClients.isEmpty()) return;
        byte[] msg = ("data:" + json + "\n\n").getBytes(StandardCharsets.UTF_8);
        for (OutputStream os : sseClients) {
            try {
                synchronized (os) { os.write(msg); os.flush(); }
            } catch (IOException e) {
                sseClients.remove(os);
                try { os.close(); } catch (IOException ignored) {}
            }
        }
    }

    private void serveHtml(Socket socket) throws IOException {
        String pinForClient = (authMode.get() == AuthMode.PIN) ? requiredPin.get() : "";
        byte[] body = buildViewerHtml(pinForClient).getBytes(StandardCharsets.UTF_8);
        PrintStream ps = new PrintStream(socket.getOutputStream());
        ps.print("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n");
        ps.print("Content-Length: " + body.length + "\r\nConnection: close\r\n\r\n");
        ps.flush();
        socket.getOutputStream().write(body);
        socket.getOutputStream().flush();
        socket.close();
    }

    private static String jsStringLiteral(String s) {
        if (s == null) s = "";
        StringBuilder sb = new StringBuilder("'");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' || c == '\'') sb.append('\\');
            sb.append(c);
        }
        return sb.append('\'').toString();
    }

    private String buildViewerHtml(String pin) {
        return "<!DOCTYPE html><html lang='en'><head>"
+ "<meta charset='utf-8'>"
+ "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1'>"
+ "<title>Miroir</title>"
+ "<style>"
+ ":root{--bg:#0a0a0f;--sur:#13131a;--bdr:#1e1e2e;--acc:#4f8ef7;--ac2:#7c5cbf;--txt:#e2e2f0;--mut:#555570;--grn:#22c55e;--red:#ef4444;--yel:#f59e0b;--org:#f97316;}"
+ "*{margin:0;padding:0;box-sizing:border-box;}"
+ "html,body{height:100%;background:var(--bg);color:var(--txt);font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;overflow:hidden;}"
+ "#app{display:flex;flex-direction:column;height:100vh;}"
+ "#topbar{display:flex;align-items:center;padding:8px 14px;background:var(--sur);border-bottom:1px solid var(--bdr);flex-shrink:0;gap:10px;}"
+ "#topbar h1{font-size:.95rem;font-weight:700;letter-spacing:.06em;background:linear-gradient(90deg,var(--acc),var(--ac2));-webkit-background-clip:text;-webkit-text-fill-color:transparent;white-space:nowrap;}"
+ "#badge{display:flex;align-items:center;gap:5px;font-size:.72rem;color:var(--mut);}"
+ "#dot{width:7px;height:7px;border-radius:50%;background:var(--grn);box-shadow:0 0 5px var(--grn);animation:pulse 2s infinite;}"
+ "#dot.slow{background:var(--org);box-shadow:0 0 5px var(--org);}"
+ "#dot.dead{background:var(--red);box-shadow:0 0 5px var(--red);animation:none;}"
+ "@keyframes pulse{0%,100%{opacity:1}50%{opacity:.3}}"
+ "#controls{display:flex;align-items:center;gap:6px;margin-left:auto;}"
+ ".cb{background:var(--sur);border:1px solid var(--bdr);color:var(--txt);padding:4px 10px;border-radius:5px;cursor:pointer;font-size:.78rem;white-space:nowrap;transition:border-color .15s,color .15s;}"
+ ".cb:hover{border-color:var(--acc);color:var(--acc);}.cb.on{background:var(--acc);border-color:var(--acc);color:#fff;}"
+ "#stage{flex:1;display:flex;align-items:center;justify-content:center;position:relative;overflow:hidden;background:#000;}"
+ "#si{display:block;width:100%;height:100%;object-fit:contain;}"
+ "#si:-webkit-full-screen{width:100vw!important;height:100vh!important;max-width:100vw;max-height:100vh;object-fit:contain;background:#000;}"
+ "#si:fullscreen{width:100vw!important;height:100vh!important;max-width:100vw;max-height:100vh;object-fit:contain;background:#000;}"
+ "#overlay{position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;background:rgba(0,0,0,.75);}"
+ "#overlay span{font-size:1rem;color:var(--mut);text-align:center;padding:0 20px;}"
+ "#spinner{width:36px;height:36px;border:3px solid var(--bdr);border-top-color:var(--acc);border-radius:50%;animation:spin .8s linear infinite;}"
+ "@keyframes spin{to{transform:rotate(360deg)}}"
+ "#err-toast{position:absolute;bottom:50px;left:50%;transform:translateX(-50%);background:#1a0a0a;border:1px solid var(--red);color:#fca5a5;padding:10px 18px;border-radius:8px;font-size:.82rem;max-width:420px;text-align:center;display:none;z-index:200;box-shadow:0 4px 20px rgba(0,0,0,.6);}"
+ "#err-toast.warn{border-color:var(--yel);color:#fcd34d;background:#1a1500;}"
+ "#err-panel{position:absolute;top:0;right:0;bottom:0;width:340px;background:#0d0d14;border-left:1px solid var(--bdr);overflow-y:auto;z-index:150;display:none;flex-direction:column;}"
+ "#err-panel.open{display:flex;}"
+ "#err-panel-hdr{display:flex;align-items:center;justify-content:space-between;padding:10px 14px;border-bottom:1px solid var(--bdr);flex-shrink:0;}"
+ "#err-panel-hdr h3{font-size:.85rem;color:var(--txt);}"
+ "#err-close{background:none;border:none;color:var(--mut);cursor:pointer;font-size:1rem;padding:2px 6px;}"
+ "#err-list{flex:1;overflow-y:auto;padding:8px;}"
+ ".err-item{margin-bottom:8px;padding:8px 10px;border-radius:6px;background:#13131a;border-left:3px solid var(--bdr);font-size:.75rem;}"
+ ".err-item.INFO{border-color:var(--acc);}.err-item.WARNING{border-color:var(--yel);}.err-item.ERROR{border-color:var(--red);}.err-item.FATAL{border-color:var(--red);background:#1a0808;}"
+ ".err-src{font-weight:700;color:var(--txt);margin-bottom:3px;}.err-msg{color:#aaa;line-height:1.4;}.err-time{color:var(--mut);font-size:.68rem;margin-top:4px;}"
+ "#bottombar{padding:6px 14px;background:var(--sur);border-top:1px solid var(--bdr);display:flex;align-items:center;gap:10px;flex-shrink:0;font-size:.7rem;color:var(--mut);}"
+ "#fps{color:var(--acc);font-weight:700;min-width:40px;}"
+ "#lat{color:var(--yel);font-weight:700;min-width:50px;}"
+ ".spark{display:inline-block;vertical-align:middle;width:48px;height:1em;margin-left:4px;}"
+ "#abar-w{flex:1;max-width:140px;height:3px;background:var(--bdr);border-radius:2px;overflow:hidden;}"
+ "#abar{height:100%;width:0%;background:linear-gradient(90deg,var(--acc),var(--ac2));transition:width .07s;}"
+ "#res{margin-left:auto;}"
+ "#err-badge{cursor:pointer;padding:2px 7px;border-radius:4px;background:transparent;font-size:.7rem;display:none;}"
+ "#err-badge.has-errors{display:inline;background:#2a0a0a;border:1px solid var(--red);color:#fca5a5;}"
+ "#err-badge.has-warnings{background:#1a1200;border:1px solid var(--yel);color:#fcd34d;}"
+ "#apanel{display:none;position:absolute;top:46px;right:10px;background:var(--sur);border:1px solid var(--bdr);border-radius:10px;padding:14px;z-index:100;min-width:220px;box-shadow:0 8px 32px rgba(0,0,0,.5);}"
+ "#apanel.open{display:block;}"
+ "#apanel h3{font-size:.8rem;color:var(--mut);letter-spacing:.08em;margin-bottom:10px;}"
+ ".ar{display:flex;align-items:center;justify-content:space-between;margin-bottom:8px;font-size:.8rem;}"
+ ".ar label{color:var(--txt);}"
+ ".asel{background:var(--bg);border:1px solid var(--bdr);color:var(--txt);padding:3px 6px;border-radius:5px;font-size:.78rem;}"
+ "</style></head><body>"
+ "<div id='app'>"
+ "<div id='topbar'>"
+ "<h1>Miroir</h1>"
+ "<div id='badge'><div id='dot'></div><span id='stxt'>Connecting...</span></div>"
+ "<div id='controls'>"
+ "<button class='cb on' id='btn-a' onclick='toggleAudio()'>Audio ON</button>"
+ "<button class='cb' id='btn-as' onclick='togglePanel()'>Settings</button>"
+ "<button class='cb' onclick='toggleFs()'>Fullscreen</button>"
+ "</div></div>"
+ "<div id='apanel'>"
+ "<h3>AUDIO SETTINGS</h3>"
+ "<div class='ar'><label>Latency</label>"
+ "<select class='asel' id='sel-lat'>"
+ "<option value='0.08'>Low (80ms)</option>"
+ "<option value='0.15' selected>Normal (150ms)</option>"
+ "<option value='0.3'>Stable (300ms)</option>"
+ "<option value='0.6'>Buffered (600ms)</option>"
+ "</select></div>"
+ "</div>"
+ "<div id='err-panel'>"
+ "<div id='err-panel-hdr'><h3>Diagnostics</h3><button id='err-close' onclick='closeErrPanel()'>x</button></div>"
+ "<div id='err-list'><p style='color:var(--mut);font-size:.78rem;padding:10px;'>No events yet.</p></div>"
+ "</div>"
+ "<div id='stage'>"
+ "<img id='si' alt='stream' onload='onLoad()' onerror='onErr()' onabort='onAbort()'/>"
+ "<div id='overlay'><div id='spinner'></div><span id='ovtxt'>Bonjour! Connecting...</span></div>"
+ "</div>"
+ "<div id='err-toast'></div>"
+ "<div id='bottombar'>"
+ "<span id='fps'>- fps</span><canvas class='spark' id='fpsSpark'></canvas>"
+ "<span id='lat'>- ms</span><canvas class='spark' id='latSpark'></canvas>"
+ "<div id='abar-w'><div id='abar'></div></div>"
+ "<span id='res'>-</span>"
+ "<span id='err-badge' onclick='openErrPanel()'></span>"
+ "</div></div>"
+ "<script>"
+ "var PIN=" + jsStringLiteral(pin) + ";"
+ "var PINQ=PIN?('pin='+encodeURIComponent(PIN)):'';"
+ "var si=document.getElementById('si');"
+ "var overlay=document.getElementById('overlay');"
+ "var ovtxt=document.getElementById('ovtxt');"
+ "var stxt=document.getElementById('stxt');"
+ "var fpsCtr=document.getElementById('fps');"
+ "var latCtr=document.getElementById('lat');"
+ "var resCtr=document.getElementById('res');"
+ "var fpsSpark=document.getElementById('fpsSpark');"
+ "var latSpark=document.getElementById('latSpark');"
+ "var abar=document.getElementById('abar');"
+ "var btnA=document.getElementById('btn-a');"
+ "var errBadge=document.getElementById('err-badge');"
+ "var errToast=document.getElementById('err-toast');"
+ "var errCount=0,warnCount=0,toastTimer=null;"
+ "function showToast(msg,isWarn){"
+ "  errToast.textContent=msg;errToast.className=isWarn?'warn':'';"
+ "  errToast.style.display='block';"
+ "  if(toastTimer)clearTimeout(toastTimer);"
+ "  toastTimer=setTimeout(function(){errToast.style.display='none';},6000);"
+ "}"
+ "function addErrItem(err){"
+ "  var el=document.createElement('div');"
+ "  el.className='err-item '+(err.level||'INFO');"
+ "  var t=new Date(err.ts||Date.now()).toLocaleTimeString();"
+ "  function add(c,txt){var d=document.createElement('div');d.className=c;d.textContent=txt;el.appendChild(d);}"
+ "  add('err-src','['+(err.source||'?')+'] '+(err.level||''));add('err-msg',err.msg||'');add('err-time',t);"
+ "  var list=document.getElementById('err-list');"
+ "  if(list.children.length===1&&list.children[0].tagName==='P')list.innerHTML='';"
+ "  list.insertBefore(el,list.firstChild);"
+ "  while(list.children.length>50)list.removeChild(list.lastChild);"
+ "}"
+ "function handleErrEvent(err){"
+ "  addErrItem(err);"
+ "  var lvl=err.level||'INFO';"
+ "  if(lvl==='ERROR'||lvl==='FATAL'){"
+ "    errCount++;showToast('['+err.source+'] '+err.msg,false);"
+ "    errBadge.textContent=errCount+' error'+(errCount>1?'s':'');"
+ "    errBadge.className='has-errors';"
+ "  } else if(lvl==='WARNING'){"
+ "    warnCount++;"
+ "    if(errCount===0){errBadge.textContent=warnCount+' warning'+(warnCount>1?'s':'');errBadge.className='has-warnings';}"
+ "    showToast('['+err.source+'] '+err.msg,true);"
+ "  }"
+ "}"
+ "function openErrPanel(){document.getElementById('err-panel').classList.add('open');}"
+ "function closeErrPanel(){document.getElementById('err-panel').classList.remove('open');}"
+ "var vRetry=0,vTimer=null,knownSession=0,lastSse=Date.now(),es=null;"
+ "function connectVideo(){si.src='';si.src='/stream?t='+Date.now()+(PINQ?'&'+PINQ:'');}"
// onload fires for every MJPEG frame, so latency is timed with a separate /ping request.
// Resource Timing's requestStart..responseStart leaves out the TCP/TLS setup of each new connection.
+ "var pingBusy=false,lastRtt=0,lastPingOk=Date.now(),live=false;"
+ "function ping(){"
+ "  if(pingBusy||document.hidden)return;pingBusy=true;"
+ "  var url=location.origin+'/ping?t='+Date.now()+(PINQ?'&'+PINQ:''),t0=performance.now();"
+ "  var ac=window.AbortController?new AbortController():null;"
+ "  var to=setTimeout(function(){if(ac)ac.abort();},8000);"
+ "  fetch(url,{cache:'no-store',signal:ac?ac.signal:undefined}).then(function(r){"
+ "    if(!r.ok)throw new Error(r.status);"
+ "    var rtt=performance.now()-t0;"
+ "    var e=performance.getEntriesByName(url).pop();"
+ "    if(e&&e.requestStart>0&&e.responseStart>=e.requestStart)rtt=e.responseStart-e.requestStart;"
+ "    if(performance.clearResourceTimings)performance.clearResourceTimings();"
+ "    rtt=Math.round(rtt);lastRtt=rtt;lastPingOk=Date.now();"
+ "    latCtr.textContent=rtt+' ms';drawSpark(latSpark,rtt,50);"
+ "  }).catch(function(){latCtr.textContent='- ms';}).then(function(){clearTimeout(to);pingBusy=false;health();});"
+ "}"
+ "setInterval(ping,2000);ping();"
// Status dot: green when pings are quick, orange when slow or a ping is overdue, red once
// pings have stopped coming back or the video is down
+ "var dot=document.getElementById('dot');"
// The tab title carries the same state, so it shows from another tab
+ "var TICON={'':'\\u{1F7E2}',slow:'\\u{1F7E0}',dead:'\\u{1F534}'};"
+ "function setStatus(st,txt){dot.className=st;stxt.textContent=txt;document.title=TICON[st]+' '+txt+' | Miroir';}"
+ "function health(){"
+ "  if(!live||document.hidden)return;"
+ "  var age=Date.now()-lastPingOk,sseAge=Date.now()-lastSse;"
+ "  var st=age>8000?'dead':(age>4500||lastRtt>250||sseAge>11000)?'slow':'';"
+ "  setStatus(st,st==='dead'?'Timed out':st==='slow'?'Slow':'Live');"
+ "}"
+ "setInterval(health,1000);"
+ "document.addEventListener('visibilitychange',function(){if(!document.hidden){lastPingOk=Date.now();lastSse=Date.now();ping();}});"
+ "function onLoad(){"
+ "  vRetry=0;if(vTimer){clearTimeout(vTimer);vTimer=null;}"
+ "  overlay.style.display='none';if(!live){live=true;setStatus('','Live');}"
+ "}"
+ "function onErr(){"
+ "  if(vTimer)clearTimeout(vTimer);"
+ "  var delay=Math.min(8000,1000*Math.pow(2,vRetry));vRetry++;live=false;"
+ "  overlay.style.display='flex';setStatus('dead','Reconnecting...');"
+ "  ovtxt.textContent='Retry in '+(delay/1000|0)+'s';"
// Clear vTimer when it fires, otherwise onAbort and the watchdog think a retry is still pending
+ "  vTimer=setTimeout(function(){vTimer=null;ovtxt.textContent='Connecting...';connectVideo();},delay);"
+ "}"
+ "function onAbort(){"
+ "  if(!vTimer){"
+ "    vRetry=0;live=false;setStatus('dead','Reconnecting...');"
+ "    ovtxt.textContent='Connection lost...';"
+ "    overlay.style.display='flex';"
+ "    connectVideo();"
+ "  }"
+ "}"
// No SSE message for 15s (the server pings every 5s) means the connection is dead
+ "setInterval(function(){"
+ "  if(Date.now()-lastSse>15000){lastSse=Date.now();if(es)es.close();sse();if(!vTimer)onAbort();}"
+ "},3000);"
+ "connectVideo();"
+ "function drawSpark(c,v,m){if(!c)return;var x=c.getContext('2d');if(!x)return;var h=c._h||(c._h=[]);if(h.length&&Math.abs(v-h[h.length-1])<m*0.02)return;h.push(v);if(h.length>50)h.shift();var M=Math.max(m,Math.max.apply(null,h));x.clearRect(0,0,c.width,c.height);x.strokeStyle='#4f8ef7';x.lineWidth=1;x.beginPath();for(var i=0;i<h.length;i++){var px=h.length>1?(i/(h.length-1))*c.width:0;var py=c.height-1-(h[i]/M)*(c.height-2);if(i===0)x.moveTo(px,py);else x.lineTo(px,py);}x.stroke();}"
+ "var sseTimer=null;"
+ "function sse(){"
+ "  if(sseTimer){clearTimeout(sseTimer);sseTimer=null;}"
+ "  if(es)es.close();"
+ "  es=new EventSource('/events'+(PINQ?'?'+PINQ:''));"
+ "  es.onmessage=function(e){"
+ "    lastSse=Date.now();"
+ "    try{"
+ "      var d=JSON.parse(e.data);"
+ "      if(d.type==='ping'){if(d.fps!=null){fpsCtr.textContent=d.fps.toFixed(1)+' fps';drawSpark(fpsSpark,d.fps,60);}return;}"
+ "      if(d.type==='error'&&d.error){handleErrEvent(d.error);return;}"
+ "      if(d.w&&d.h){"
+ "        si.setAttribute('width',d.w);si.setAttribute('height',d.h);"
+ "        si.style.aspectRatio=d.w+'/'+d.h;"
+ "        resCtr.textContent=(d.w>=d.h?'Landscape':'Portrait')+' '+d.w+'x'+d.h;"
+ "      }"
+ "      if(d.type==='session'){"
+ "        var sid=d.id;"
+ "        if(sid!==knownSession&&knownSession!==0){"
+ "          knownSession=sid;"
+ "          if(vTimer){clearTimeout(vTimer);vTimer=null;}"
+ "          vRetry=0;ovtxt.textContent='Stream restarted...';overlay.style.display='flex';"
+ "          setTimeout(connectVideo,300);"
+ "          if(audioWanted||btnA.textContent==='No audio'){audioWanted=true;_stopAudioInternal();aRetry=0;setTimeout(startAudio,500);}"
+ "        } else {knownSession=sid;}"
+ "      }"
+ "    }catch(ex){console.warn('SSE parse error:',ex);}"
+ "  };"
+ "  es.onerror=function(){es.close();if(!sseTimer)sseTimer=setTimeout(sse,3000);};"
+ "}"
+ "sse();"
+ "function toggleFs(){"
+ "  var inFs=document.fullscreenElement||document.webkitFullscreenElement;"
+ "  if(!inFs){var r=si.requestFullscreen||si.webkitRequestFullscreen;if(r)r.call(si).catch(function(e){showToast('Fullscreen error: '+e.message,true);});}"
+ "  else{var x=document.exitFullscreen||document.webkitExitFullscreen;if(x)x.call(document);}"
+ "}"
+ "function togglePanel(){document.getElementById('apanel').classList.toggle('open');}"
+ "document.addEventListener('click',function(e){"
+ "  var p=document.getElementById('apanel'),b=document.getElementById('btn-as');"
+ "  if(p.classList.contains('open')&&!p.contains(e.target)&&e.target!==b)p.classList.remove('open');"
+ "});"
+ "var actx=null,aActive=false,aReader=null,nextT=0;"
+ "var SR=44100,CH=2,MAX_AHEAD=1.0;"
+ "var CHUNK=1024;"
+ "var aRetry=0,audioWanted=true,aTimer=null;"
+ "function getLat(){return parseFloat(document.getElementById('sel-lat').value);}"
+ "async function startAudio(){"
+ "  if(!audioWanted || aActive)return;"
+ "  try{"
+ "    if(actx){try{actx.close().catch(function(){});}catch(e){}actx=null;}"
+ "    actx=new(window.AudioContext||window.webkitAudioContext)();"
+ "    await actx.resume();"
+ "    var analyser=actx.createAnalyser();analyser.fftSize=128;"
+ "    analyser.connect(actx.destination);"
+ "    var arr=new Uint8Array(analyser.frequencyBinCount);"
+ "    (function bar(){if(!aActive)return;analyser.getByteFrequencyData(arr);var s=0;for(var i=0;i<arr.length;i++)s+=arr[i];abar.style.width=Math.min(100,s/arr.length*2.5)+'%';requestAnimationFrame(bar);})();"
+ "    var resp=await fetch('/audio'+(PINQ?'?'+PINQ:''));"
+ "    if(!resp.ok)throw new Error('HTTP '+resp.status);"
+ "    var hSR=resp.headers.get('X-Audio-SampleRate'),hCH=resp.headers.get('X-Audio-Channels'),hBits=resp.headers.get('X-Audio-Bits');"
+ "    SR=hSR?parseInt(hSR):44100;CH=hCH?parseInt(hCH):2;"
+ "    var BITS=hBits?parseInt(hBits):16;"
+ "    var BPS=BITS/8;"
+ "    var CHUNK_BYTES=CHUNK*CH*BPS;"
+ "    aReader=resp.body.getReader();"
+ "    aActive=true;aRetry=0;btnA.textContent='Audio ON';btnA.classList.add('on');"
+ "    nextT=actx.currentTime+getLat();"
+ "    var left=new Uint8Array(0);"
+ "    while(aActive){"
+ "      var res=await aReader.read();if(res.done||!aActive)break;"
+ "      var merged=new Uint8Array(left.length+res.value.length);"
+ "      merged.set(left);merged.set(res.value,left.length);"
+ "      var off=0;"
+ "      while(off+CHUNK_BYTES<=merged.length){"
+ "        var sl=merged.slice(off,off+CHUNK_BYTES);off+=CHUNK_BYTES;"
+ "        var buf=actx.createBuffer(CH,CHUNK,SR);"
+ "        var dv=new DataView(sl.buffer,sl.byteOffset);"
+ "        for(var ch=0;ch<CH;ch++){var c=buf.getChannelData(ch);for(var i=0;i<CHUNK;i++){"
+ "          var idx=(i*CH+ch)*BPS;"
+ "          if(BITS===8)c[i]=(dv.getUint8(idx)-128)/128;"
+ "          else if(BITS===32)c[i]=dv.getFloat32(idx,true);"
+ "          else c[i]=dv.getInt16(idx,true)/32768;"
+ "        }}"
+ "        var src=actx.createBufferSource();src.buffer=buf;src.connect(analyser);"
+ "        var now=actx.currentTime;"
+ "        if(nextT<now)nextT=now+getLat();"
+ "        if(nextT-now>MAX_AHEAD)nextT=now+getLat();"
+ "        src.start(nextT);nextT+=buf.duration;"
+ "      }"
+ "      left=merged.slice(off);"
+ "    }"
+ "    if(audioWanted&&aActive)schedAudio();"
+ "  }catch(e){"
+ "    var msg=e.message||String(e);"
+ "    if(msg.indexOf('NotAllowedError')>=0||msg.indexOf('not allowed')>=0)showToast('Audio blocked: click anywhere to enable',true);"
+ "    else if(msg.indexOf('503')>=0||msg.indexOf('501')>=0){"
// Audio off or unsupported won't change until a new session, so stop retrying
+ "      showToast(msg.indexOf('501')>=0?'Audio needs Android 10 or newer on the phone':'Audio is turned off in the app',true);"
+ "      _stopAudioInternal();audioWanted=false;btnA.textContent='No audio';btnA.classList.remove('on');return;"
+ "    }"
+ "    _stopAudioInternal();if(audioWanted)schedAudio();"
+ "  }"
+ "}"
+ "function schedAudio(){_stopAudioInternal();var d=Math.min(8000,500*Math.pow(2,aRetry));aRetry++;aTimer=setTimeout(function(){if(audioWanted)startAudio();},d);}"
+ "function _stopAudioInternal(){aActive=false;if(aReader){try{aReader.cancel();}catch(e){}aReader=null;}if(actx){try{actx.close().catch(function(){});}catch(e){}actx=null;}abar.style.width='0%';}"
+ "function stopAudio(){audioWanted=false;if(aTimer){clearTimeout(aTimer);aTimer=null;}_stopAudioInternal();btnA.textContent='Audio OFF';btnA.classList.remove('on');}"
+ "function toggleAudio(){if(audioWanted){stopAudio();}else if(!aActive){audioWanted=true;aRetry=0;startAudio();}}"
+ "window.onerror=function(msg,src,line,col,err){handleErrEvent({level:'ERROR',source:'Browser',msg:msg+(line?' (line '+line+')':''),ts:Date.now()});return false;};"
+ "window.addEventListener('unhandledrejection',function(e){handleErrEvent({level:'WARNING',source:'Browser',msg:'Unhandled promise: '+(e.reason&&e.reason.message?e.reason.message:String(e.reason)),ts:Date.now()});});"
+ "startAudio().catch(function(){});"
+ "document.addEventListener('click',function boot(){document.removeEventListener('click',boot);if(!aActive&&audioWanted)startAudio();},{once:true});"
+ "</script></body></html>";
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Streaming", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(int port) {
        PendingIntent stopPi = PendingIntent.getService(this, 0,
            new Intent(this, MiroirService.class).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        // Bring the existing activity forward instead of stacking a second one on it
        PendingIntent mainPi = PendingIntent.getActivity(this, 0,
            new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Streaming live")
            .setContentText("Port " + port + ", " + viewerText(videoClients.size()))
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentIntent(mainPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build();
    }

    static String viewerText(int n) {
        return n == 0 ? "no viewers" : n == 1 ? "1 viewer" : n + " viewers";
    }

    /** Refreshes the viewer count; skipped once stopped so it can't bring back a dismissed notification. */
    private void updateNotification() {
        if (!running) return;
        // Never let a failed notification update take a viewer's stream down with it
        try {
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, buildNotification(savedPort));
        } catch (RuntimeException e) {
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Notification update failed: " + e.getMessage());
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        stopCapture();
        try { if (serverSocket != null) serverSocket.close(); } catch (IOException ignored) {}
        if (serverThread    != null) serverThread.interrupt();
        if (rebuildExecutor != null) rebuildExecutor.shutdownNow();
        if (captureExecutor != null) captureExecutor.shutdownNow();
    }
}
