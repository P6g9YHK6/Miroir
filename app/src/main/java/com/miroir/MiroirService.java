package com.miroir;

import com.miroir.core.AuthLimiter;
import com.miroir.core.RemoteControl;
import com.miroir.core.ErrorReporter;

import com.miroir.core.DeadlineStream;
import com.miroir.core.FanOut;
import com.miroir.core.SoundMix;
import com.miroir.core.AudioClock;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.security.auth.x500.X500Principal;

import org.json.JSONObject;

public class MiroirService extends Service {

    private static final String CHANNEL_ID    = "ScreenStreamChannel";
    private static final int    NOTIFICATION_ID = 1;
    // Resend interval for an unchanged frame: keeps idle viewers connected and detects dead ones
    private static final long   FRAME_KEEPALIVE_MS = 2000;

    /** How long an unchanged picture waits to be sent again: never sooner than the next frame would come. */
    static long keepaliveMs(long frameMs) { return Math.max(FRAME_KEEPALIVE_MS, frameMs); }
    // Then the last of a burst sent again: a browser shows a picture only once the next one starts
    private static final long   FRAME_SETTLE_MS    = 100;
    /** Also how often the viewer page's Diagnostics graphs get a new point. */

    public static final String ACTION_START      = "ACTION_START";
    /** The camera instead of the screen, with no screen capture: no consent prompt, no MediaProjection. */
    public static final String ACTION_START_CAMERA = "ACTION_START_CAMERA";
    /** Sound only from the microphone: nothing of the screen, so no capture prompt. */
    public static final String ACTION_START_MIC = "ACTION_START_MIC";
    public static final String ACTION_STOP       = "ACTION_STOP";
    public static final String ACTION_STOPPED    = "com.miroir.ACTION_STOPPED";
    public static final String ACTION_PAUSE      = "com.miroir.ACTION_PAUSE";
    public static final String ACTION_RESUME     = "com.miroir.ACTION_RESUME";
    public static final String ACTION_PAUSE_CHANGED = "com.miroir.ACTION_PAUSE_CHANGED";
    /** The camera's light on or off, from the app or the notification */
    public static final String ACTION_LIGHT = "com.miroir.ACTION_LIGHT";
    /** A camera with a light came or went, or its light changed */
    public static final String ACTION_LIGHT_CHANGED = "com.miroir.ACTION_LIGHT_CHANGED";
    static final String ACTION_VIEWERS_CHANGED      = "com.miroir.ACTION_VIEWERS_CHANGED";
    /** The settings changed during a stream; carries the same extras as ACTION_START, minus the capture grant. */
    static final String ACTION_SETTINGS             = "com.miroir.ACTION_SETTINGS";
    /** The file the certificate follows was renewed, or can't be used any more. */
    static final String ACTION_CERT_CHANGED         = "com.miroir.ACTION_CERT_CHANGED";
    /** How much moves in the picture, a few times a second while motion detection is on: for the app's live line. */
    static final String ACTION_MOTION               = "com.miroir.ACTION_MOTION";
    static final String EXTRA_MOTION_NOW            = "EXTRA_MOTION_NOW";
    static final String EXTRA_MOTION_LEVEL          = "EXTRA_MOTION_LEVEL";
    static final String EXTRA_MOTION_THRESHOLD      = "EXTRA_MOTION_THRESHOLD";
    /** An NVR turned the date stamp on or off: the app's switch follows. */
    /** The video chain changed from outside the app (an NVR's clock, a viewer): it reads it again. */
    static final String ACTION_MODS_CHANGED         = "com.miroir.ACTION_MODS_CHANGED";
    /** A viewer swapped the cameras, or the second one failed ({@link #EXTRA_SECOND_FAILED}): the camera page refreshes. */
    static final String ACTION_CAMERA_SWAPPED       = "com.miroir.ACTION_CAMERA_SWAPPED";
    static final String EXTRA_SECOND_FAILED         = "EXTRA_SECOND_FAILED";
    private static final int CERT_CHECK_S = 30;
    /** A new port or HTTPS couldn't be used, so the stream stayed where it was. */
    static final String ACTION_ADDRESS_KEPT         = "com.miroir.ACTION_ADDRESS_KEPT";
    static final String ACTION_CONTROL_RIGHTS       = "com.miroir.ACTION_CONTROL_RIGHTS";
    static final String ACTION_CONTROL_STOP         = "com.miroir.ACTION_CONTROL_STOP";
    static final String ACTION_CONTROL_ALLOW        = "com.miroir.ACTION_CONTROL_ALLOW";
    static final String ACTION_CONTROL_DENY         = "com.miroir.ACTION_CONTROL_DENY";
    static final String ACTION_CONTROL_CHANGED      = "com.miroir.ACTION_CONTROL_CHANGED";
    /** Play the stream on a Cast TV, or stop one (no host: all of them) */
    static final String ACTION_CAST                 = "com.miroir.ACTION_CAST";
    static final String ACTION_CAST_STOP            = "com.miroir.ACTION_CAST_STOP";
    static final String ACTION_CASTS_CHANGED        = "com.miroir.ACTION_CASTS_CHANGED";
    static final String EXTRA_CAST_HOST = "cast_host", EXTRA_CAST_PORT = "cast_port", EXTRA_CAST_NAME = "cast_name",
        EXTRA_CAST_KIND = "cast_kind";
    static final String EXTRA_CONTROL               = "EXTRA_CONTROL";
    static final String EXTRA_CONTROL_ID            = "EXTRA_CONTROL_ID";
    private static final String CONTROL_CHANNEL_ID  = "ControlRequests";
    private static final int    CONTROL_NOTIFICATION_ID = 2;
    private static volatile int shownViewers;
    public static final String EXTRA_USER_STOP   = "EXTRA_USER_STOP";
    public static final String EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE";
    public static final String EXTRA_DATA        = "EXTRA_DATA";
    public static final String EXTRA_PORT        = "EXTRA_PORT";
    public static final String EXTRA_QUALITY     = "EXTRA_QUALITY";
    public static final String EXTRA_FPS         = "EXTRA_FPS";
    // Below one frame a second: the time between frames in ms, 0 when EXTRA_FPS rules
    public static final String EXTRA_FRAME_MS    = "EXTRA_FRAME_MS";
    // The H.264 profile to ask the encoder for: one of VideoCodec.PROFILES
    public static final String EXTRA_H264_PROFILE = "EXTRA_H264_PROFILE";
    public static final String EXTRA_AUDIO       = "EXTRA_AUDIO";
    public static final String EXTRA_AUDIO_SR    = "EXTRA_AUDIO_SR";
    public static final String EXTRA_AUDIO_CH    = "EXTRA_AUDIO_CH";
    public static final String EXTRA_AUDIO_ENC   = "EXTRA_AUDIO_ENC";
    /** The audio chain's source: {@link SoundEnds#PHONE} or {@link SoundEnds#MIC}. */
    public static final String EXTRA_SOUND_SOURCE = "EXTRA_SOUND_SOURCE";
    /** The audio composer's chain, as {@link com.miroir.core.Composer} keeps it. */
    public static final String EXTRA_AUDIO_MODS = "EXTRA_AUDIO_MODS";
    public static final String EXTRA_AUTH_MODE   = "EXTRA_AUTH_MODE";
    public static final String EXTRA_PIN         = "EXTRA_PIN";
    public static final String EXTRA_BASIC_USER  = "EXTRA_BASIC_USER";
    public static final String EXTRA_BASIC_PASS  = "EXTRA_BASIC_PASS";
    public static final String EXTRA_HTTPS       = "EXTRA_HTTPS";
    public static final String EXTRA_HTTPS_USER_CERT = "EXTRA_HTTPS_USER_CERT";
    public static final String EXTRA_KEEP_AWAKE  = "EXTRA_KEEP_AWAKE";
    public static final String EXTRA_MDNS        = "EXTRA_MDNS";
    public static final String EXTRA_NETWORKS    = "EXTRA_NETWORKS";
    public static final String EXTRA_INTERNET    = "EXTRA_INTERNET";
    /** RTSP for NVRs, on the web port. Forces H.264, the one format RTSP is sent in. */
    public static final String EXTRA_RTSP        = "EXTRA_RTSP";
    /** RTMP: the stream pushed to a server (YouTube, Twitch, OBS). Forces H.264. The key is never logged. */
    public static final String EXTRA_RTMP        = "EXTRA_RTMP";
    public static final String EXTRA_RTMP_URL    = "EXTRA_RTMP_URL";
    public static final String EXTRA_RTMP_KEY    = "EXTRA_RTMP_KEY";
    /** Push targets with no page of their own: {"srt": {"on": true, "url": "...", "key": "..."}} */
    public static final String EXTRA_PUSHES      = "EXTRA_PUSHES";
    // WHIP: on, where to, and its Bearer token (never logged)
    public static final String EXTRA_WHIP        = "EXTRA_WHIP";
    public static final String EXTRA_WHIP_URL    = "EXTRA_WHIP_URL";
    public static final String EXTRA_WHIP_TOKEN  = "EXTRA_WHIP_TOKEN";
    /** ONVIF: NVRs find the phone on the network and learn its stream by themselves. */
    public static final String EXTRA_ONVIF       = "EXTRA_ONVIF";
    /** Browsers off: the viewer page is closed. */
    public static final String EXTRA_BROWSERS    = "EXTRA_BROWSERS";
    /** Direct links off: apps can't open the stream's addresses themselves. */
    public static final String EXTRA_DIRECT_LINKS = "EXTRA_DIRECT_LINKS";
    /** Motion detection in the streamed picture, told to NVRs as ONVIF events. Needs ONVIF. */
    public static final String EXTRA_MOTION      = "EXTRA_MOTION";
    /** 1 (large movements only) to 100 (the smallest). */
    public static final String EXTRA_MOTION_SENSITIVITY = "EXTRA_MOTION_SENSITIVITY";
    /** Seconds the motion sensor stays on after the last movement. */
    public static final String EXTRA_MOTION_HOLD = "EXTRA_MOTION_HOLD";
    /** NVRs may use the flashlight, zoom, focus, the date stamp and restart the stream. */
    public static final String EXTRA_NVR_CONTROL = "EXTRA_NVR_CONTROL";
    /** The video composer's chain, as {@link com.miroir.core.Composer} keeps it. */
    public static final String EXTRA_VIDEO_MODS  = "EXTRA_VIDEO_MODS";
    // The phone's sound alone: no picture is drawn or encoded (Android 10+, which can record it)
    public static final String EXTRA_SOUND_ONLY  = "EXTRA_SOUND_ONLY";
    /** How the viewer page plays picture and sound together: {@link #AV_SYNC} or {@link #AV_LOW_DELAY}. */
    public static final String EXTRA_AV_MODE     = "EXTRA_AV_MODE";
    /** One MP4 with both, in step (/live.mp4); or the fastest player, with the sound apart. */
    public static final String AV_SYNC = "sync", AV_LOW_DELAY = "low_delay";
    public static final String FLIP_NONE = "none", FLIP_H = "horizontal", FLIP_V = "vertical";
    public static final String EXTRA_VIDEO_CODEC = "EXTRA_VIDEO_CODEC";
    public static final String EXTRA_AUDIO_CODEC = "EXTRA_AUDIO_CODEC";
    /** The quality follows the viewers and the phone, up to EXTRA_QUALITY. */
    public static final String EXTRA_AUTO_QUALITY = "EXTRA_AUTO_QUALITY";
    /** What auto quality leaves as set: {@link AutoQuality#QUALITY}, {@link AutoQuality#SIZE}, {@link AutoQuality#FPS} bits. */
    public static final String EXTRA_AUTO_LOCKS   = "EXTRA_AUTO_LOCKS";
    public static final String EXTRA_FIT_VIEWER   = "EXTRA_FIT_VIEWER";
    /** Lets viewers see the phone's battery, heat and Wi-Fi in the page's Diagnostics. */
    public static final String EXTRA_SHARE_DIAGNOSTICS = "EXTRA_SHARE_DIAGNOSTICS";
    public static final String EXTRA_FRONT_APP = "EXTRA_FRONT_APP";
    /** 0: no camera, {@link Compositor#INSTEAD} or {@link Compositor#OVER} the screen. */
    public static final String EXTRA_CAMERA        = "EXTRA_CAMERA";
    /** The lens, as {@link com.miroir.core.Camera.Lens#key} gives it. */
    public static final String EXTRA_CAMERA_LENS   = "EXTRA_CAMERA_LENS";
    public static final String EXTRA_CAMERA_FRONT  = "EXTRA_CAMERA_FRONT";
    /** The other side's lens as a second camera, for a bubble of it; "" for none. */
    public static final String EXTRA_CAMERA_LENS2  = "EXTRA_CAMERA_LENS2";
    /** True: the size is in pixels (EXTRA_MAX_WIDTH/HEIGHT, EXTRA_EXACT_SIZE). False: a share of the screen. */
    public static final String EXTRA_SIZE_PX       = "EXTRA_SIZE_PX";
    /** The share of the screen's own resolution, 10 to 100. */
    public static final String EXTRA_SIZE_PERCENT  = "EXTRA_SIZE_PERCENT";

    public static final String CODEC_MJPEG = "mjpeg", CODEC_H264 = "h264", CODEC_H265 = "h265";
    public static final String CODEC_PCM   = "pcm",   CODEC_OPUS = "opus";

    public static final String EXTRA_MAX_WIDTH  = "EXTRA_MAX_WIDTH";
    public static final String EXTRA_MAX_HEIGHT = "EXTRA_MAX_HEIGHT";
    /** The width and height are the stream's own, not limits for the screen's shape to fit in. */
    public static final String EXTRA_EXACT_SIZE = "EXTRA_EXACT_SIZE";

    // Changed whenever the key spec changes, so existing installs get a new key

    public enum AuthMode { NONE, PIN, BASIC }

    private static final AtomicInteger  jpegQuality     = new AtomicInteger(70);
    private static final AtomicInteger  targetFps       = new AtomicInteger(24);
    private static final AtomicInteger  slowFrameMs     = new AtomicInteger(0);
    private static final AtomicReference<String> h264Profile = new AtomicReference<>(com.miroir.core.VideoCodec.AUTO);
    // The streaming service, for what only it knows (the profile its encoder makes)
    private static volatile MiroirService live;
    private static final AtomicBoolean  autoQuality     = new AtomicBoolean(false);
    /** No bigger than the largest viewer draws it, from what the pages say */
    private static final AtomicBoolean  fitViewer       = new AtomicBoolean(false);
    private static final ViewerFit      fit             = new ViewerFit();
    private static volatile int         fitPercent      = 100;
    // What the stream uses right now when it adjusts by itself
    private static final AtomicInteger  liveQuality     = new AtomicInteger(70);
    private static final long           AUTO_LOOK_S     = 2;
    private final AutoQuality           auto            = new AutoQuality(70, 100, 24);
    private static final AtomicInteger  livePercent     = new AtomicInteger(100);
    private static final AtomicInteger  liveFps         = new AtomicInteger(24);
    private static volatile int         autoLocks;
    private static volatile boolean     shareDiagnostics, frontApp;
    /** Everything sent to viewers, and the encoded frames' bytes, for the page's Diagnostics. */
    static final AtomicLong             bytesSent       = com.miroir.core.FanOut.BYTES_SENT;
    private static final AtomicLong     frameBytes      = new AtomicLong();
    /** The share of the time the phone spent encoding at the last look, MJPEG only. */
    private volatile float              lastLoad;
    private static volatile int         cameraMode;
    private static volatile String      cameraLens = "", cameraLens2 = "";
    private static volatile boolean     cameraFront;
    /** The second camera failed on this phone: not tried again until its settings change. */
    private volatile boolean            secondFailed;
    // While a camera is on, the screen and the camera are mixed here before the stream gets them
    private volatile Compositor         compositor;
    private volatile com.miroir.core.Camera.Feed         camera;
    // Time spent turning frames into JPEGs, and the frame count, as of the last look
    private final AtomicLong encodeNanos = new AtomicLong();
    // For scripts/perf-test.sh, through dump(): what the app does, viewers or not
    private final AtomicLong perfCaptured = new AtomicLong(), perfCodecFrames = new AtomicLong(),
        perfAccepted = new AtomicLong(), perfAudioReads = new AtomicLong();
    /** Requests by path, viewers hung up on, and pages let go for not reading their events. */
    private final java.util.concurrent.ConcurrentHashMap<String, AtomicLong> perfRequests =
        new java.util.concurrent.ConcurrentHashMap<>();
    private final AtomicLong perfHungUp = new AtomicLong(), perfRefused = new AtomicLong();
    private long encodeNanosSeen, lookedAt;
    private int  framesSeen;
    private static volatile boolean     exactSize, sizePx;
    private static volatile int         sizePercent = 100;
    private static final AtomicBoolean  audioEnabled    = new AtomicBoolean(true);
    private static final AtomicBoolean  httpsEnabled    = new AtomicBoolean(false);
    private static final AtomicBoolean  httpsUserCert   = new AtomicBoolean(false);
    private static final AtomicBoolean  mdnsEnabled     = new AtomicBoolean(true);
    private static final AtomicBoolean  rtspEnabled     = new AtomicBoolean(false);
    private static final AtomicBoolean  whipEnabled     = new AtomicBoolean(false);
    private static volatile String      whipUrl = "", whipToken = "";
    private static final AtomicBoolean  onvifEnabled    = new AtomicBoolean(false);
    private static final AtomicBoolean  rtmpEnabled     = new AtomicBoolean(false);
    private static volatile String      rtmpUrl = "", rtmpKey = "";
    /** By push id: its address and key, for those on */
    private static volatile java.util.Map<String, String[]> pushes = java.util.Collections.emptyMap();
    /** The modules sending the stream out by themselves (Hub.pushing): viewers of a kind */
    private static final java.util.Set<String> pushers = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private static final AtomicBoolean  browsersEnabled = new AtomicBoolean(true);
    private static final AtomicBoolean  directLinks     = new AtomicBoolean(true);
    private static final AtomicBoolean  motionEnabled   = new AtomicBoolean(false);
    /** The composers' chains, as the app last sent them. */
    static final com.miroir.core.Composer<com.miroir.core.VideoStep> videoMods = com.miroir.core.Composer.video();
    static final com.miroir.core.Composer<com.miroir.core.AudioStep> audioMods = com.miroir.core.Composer.audio();
    private static volatile String audioModsSent;


    private static volatile int         motionSensitivity = 50, motionHoldS = 5;
    private static volatile Crop        crop = Crop.NONE;
    /** The chain turns the picture a quarter: the stream's width and height swap. */
    private static volatile boolean     turned;
    private static volatile boolean     soundOnly;
    private static volatile String      avMode = AV_LOW_DELAY;
    // Privacy pause: viewers get a "Paused" card and no audio until resumed
    private static final AtomicBoolean  paused          = new AtomicBoolean(false);
    // Opt-in codecs; /stream (MJPEG) and /audio (PCM) stay the defaults
    private static final AtomicReference<String> videoCodec = new AtomicReference<>(CODEC_MJPEG);
    private static final AtomicReference<String> audioCodec = new AtomicReference<>(CODEC_PCM);
    private static volatile String soundSource = SoundEnds.PHONE;
    private static final AtomicInteger  audioSampleRate = new AtomicInteger(44100);
    private static final AtomicInteger  audioChannels   = new AtomicInteger(2);
    private static final AtomicInteger  audioEncoding   = new AtomicInteger(android.media.AudioFormat.ENCODING_PCM_16BIT);

    private static final AtomicInteger  maxWidth      = new AtomicInteger(1280);
    private static final AtomicInteger  maxHeight     = new AtomicInteger(720);

    private static final AtomicReference<AuthMode> authMode    = new AtomicReference<>(AuthMode.NONE);
    private static final AtomicReference<String>   requiredPin = new AtomicReference<>("");
    private static final AtomicReference<String>   basicUser   = new AtomicReference<>("");
    private static final AtomicReference<String>   basicPass   = new AtomicReference<>("");

    private static final AtomicReference<com.miroir.core.JpegFrames.Frame> latestFrame  = new AtomicReference<>(null);
    private static final AtomicInteger           streamWidth  = new AtomicInteger(0);
    private static final AtomicInteger           streamHeight = new AtomicInteger(0);
    private static final AtomicInteger           sessionId    = new AtomicInteger(0);
    private static final AtomicInteger           framesEncoded = new AtomicInteger(0);

    private final Object                             frameLock    = new Object();

    /** A page's events: queued by whoever has news, written by the connection's own thread. */
    private final AtomicBoolean                      rebuilding   = new AtomicBoolean(false);
    // Snapshots waiting for a JPEG: the encoder works for them as it does for a viewer
    private final AtomicInteger                      snapshotWaiters = new AtomicInteger();
    // The last snapshot decoded from H.264, so a fast timelapse costs one decode
    private final Object snapshotLock = new Object();
    private byte[] snapshotJpeg;
    private long   snapshotAt;

    private MediaProjection mediaProjection;
    /** The screen module's capture, while it runs. */
    private volatile com.miroir.core.Screen.Capture screen;
    private VirtualDisplay  virtualDisplay;
    private ImageReader     imageReader;
    private HandlerThread   imageThread;
    private Handler         imageHandler;
    private AudioRecord     audioRecord;
    // Both: the microphone, added into audioRecord's sound
    private AudioRecord     micRecord;
    private volatile Thread audioThread;
    private ServerSocket    serverSocket;
    private Thread          serverThread;
    /** The mDNS responder while it answers, null when off or the build has none. */
    private com.miroir.core.Mdns mdns;
    // H.264 session: the virtual display draws into the encoder instead of the ImageReader
    private volatile boolean      sessionH264;
    private volatile com.miroir.core.VideoCodec.Encoder h264;
    private volatile com.miroir.core.AudioCodec.Encoder opus;
    /** RTSP's sound without Opus, while recording; null without the PCM module. */
    private volatile com.miroir.core.AudioCodec.Encoder pcm;
    // The viewer page, null in a build without it; set in onCreate
    private volatile com.miroir.core.Browsers browsers;
    // The formats this build has (MP4...), each serving its own paths; set in onCreate
    private volatile java.util.List<com.miroir.core.Format> formats = java.util.Collections.emptyList();
    private volatile java.util.List<com.miroir.core.VideoListener> videoListeners = java.util.Collections.emptyList();
    private volatile java.util.List<com.miroir.core.SoundListener> soundListeners = java.util.Collections.emptyList();
    // Browsers that decode the frames without MediaSource. A viewer more than about a second
    // behind starts again from the newest keyframe: a longer queue only means seeing things late
    // AAC (the aac module), for /live.mp4 in browsers without Opus in MP4: encoded only while one watches
    private volatile com.miroir.core.AudioCodec.Encoder aac;
    private volatile boolean aacWanted;
    private final Object aacLock = new Object();
    private final Runnable stopAacIfUnused = () -> { if (!aacWanted) stopAac(); };
    // The formats of the sound as recorded (/audio), from the formats
    private volatile java.util.List<com.miroir.core.RawSound> rawSounds = java.util.Collections.emptyList();
    // RTSP gets the raw records, and the sound as timed Opus packets or 16-bit big-endian samples
    private final FanOut rtspVideo   = new FanOut(30, this::onH264ViewersChanged);
    private final FanOut rtspAudio   = new FanOut(50, this::onAudioListenersChanged);
    // The recording rests while nobody listens; this wakes it
    private final Object audioLock = new Object();

    private void onAudioListenersChanged(boolean ignored) {
        synchronized (audioLock) { audioLock.notifyAll(); }
    }

    /** Encoded sound for the formats. */
    private final com.miroir.core.SoundListener toFormats = (track, packet, samples, ptsUs) -> {
        for (com.miroir.core.SoundListener l : soundListeners) l.soundPacket(track, packet, samples, ptsUs);
    };

    private void soundEnded(String codec) {
        for (com.miroir.core.SoundListener l : soundListeners) l.soundEnded(codec);
    }

    /** The AAC track for a {@code /live.mp4?audio=aac} viewer, starting the encoder; null without sound. */
    private com.miroir.core.SoundTrack startAac() {
        synchronized (aacLock) {
            com.miroir.core.AudioCodec.Encoder a = aac;
            if (a != null) return a.track();
            com.miroir.core.Module codec = com.miroir.core.Modules.find("aac");
            if (!(codec instanceof com.miroir.core.AudioCodec)) return null;
            if (audioThread == null || currentAudioBits != 16 || currentAudioChannels <= 0) return null;
            try {
                a = ((com.miroir.core.AudioCodec) codec).open(currentAudioRate, currentAudioChannels,
                    new com.miroir.core.AudioCodec.Outputs(null, toFormats));
            } catch (Exception e) {
                ErrorReporter.get().warn(ErrorReporter.Source.AUDIO_CAPTURE,
                    "No AAC encoder on this phone (" + e.getMessage() + "), the picture plays without sound");
                return null;
            }
            aac = a;
            ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE, "AAC encoder started for a viewer");
            return a.track();
        }
    }

    private void stopAac() {
        synchronized (aacLock) {
            com.miroir.core.AudioCodec.Encoder a = aac;
            aac = null;
            if (a != null) {
                a.stop();
                ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE, "AAC encoder stopped");
            }
        }
        soundEnded("aac");
    }

    /**
     * Something takes Opus: RTSP or WHIP (both through rtspAudio), or a format carrying it. A
     * Safari, TV, HLS or RTMP listener takes AAC or PCM, so Opus isn't encoded for nobody then.
     */
    private boolean opusTaken() {
        if (rtspAudio.size() > 0) return true;
        for (com.miroir.core.Format f : formats) if (f.wantsSound("opus")) return true;
        return false;
    }

    private boolean audioWanted() {
        if (paused.get()) return false;
        if (rtspAudio.size() > 0 || !pushers.isEmpty()) return true;
        for (com.miroir.core.Format f : formats) if (f.wantsSound()) return true;
        return false;
    }
    // The rtsp module, null in builds without it, found once the modules are up; rtspOn while it takes connections
    private volatile com.miroir.core.Rtsp rtsp;
    private volatile boolean rtspOn;

    private static com.miroir.core.OnvifCamera onvifModule() {
        return com.miroir.core.Modules.first(com.miroir.core.OnvifCamera.class);
    }

    /** Motion started or ended, for the NVRs subscribed over ONVIF. */
    private void onvifMotion(boolean on) {
        com.miroir.core.OnvifCamera o = onvif;
        if (o != null) o.motion(on, System.currentTimeMillis());
    }

    /** A zoom, 0 (widest) to 1 (closest). */

    private static com.miroir.core.Rtsp rtspModule() {
        return com.miroir.core.Modules.first(com.miroir.core.Rtsp.class);
    }
    // The onvif module, null in builds without it; discoveryOn while it answers discovery
    private volatile com.miroir.core.OnvifCamera onvif;
    private boolean discoveryOn;
    // Wi-Fi, a VPN or a hotspot coming and going while streaming: mDNS and discovery listen per network
    private android.net.ConnectivityManager.NetworkCallback networkWatch;
    private volatile String networkShape = "";
    private final Handler mainHandler = new Handler(android.os.Looper.getMainLooper());
    private final Runnable networksSettled = () -> {
        try { this.rebuildExecutor.execute(this::onNetworksChanged); } catch (java.util.concurrent.RejectedExecutionException ignored) {}
    };
    // What discovery was started with, to restart it when the address changes
    private String discoveryAt;
    private final com.miroir.core.OnvifCamera.Device onvifDevice = new com.miroir.core.OnvifCamera.Device() {
        @Override public String scheme() {
            String asked = onvifScheme.get();
            return asked != null ? asked : httpsEnabled.get() ? "https" : "http";
        }
        @Override public int httpPort() { return savedPort; }
        @Override public boolean rtsp() { return rtspOn; }
        @Override public boolean h264() { return sessionH264; }
        @Override public int width() { return streamWidth.get(); }
        @Override public int height() { return streamHeight.get(); }
        @Override public int fps() { return MiroirService.fps(); }
        @Override public int quality() { return MiroirService.quality(); }
        @Override public int bitrateKbps() { return h264Bitrate(capWidth, capHeight, MiroirService.fps(), MiroirService.quality()) / 1000; }
        @Override public int h264Profile() {
            com.miroir.core.VideoCodec.Encoder s = h264;
            byte[] sps = s != null ? s.sps() : null;
            return sps != null && sps.length > 1 ? sps[1] & 0xff : 0;
        }
        @Override public com.miroir.core.Login login() { return rtspLogin(); }
        @Override public AuthLimiter limiter() { return access().limiter(); }
        @Override public String deviceId() { return new Settings(MiroirService.this).deviceId(); }
        @Override public String model() { return Build.MANUFACTURER + " " + Build.MODEL; }
        @Override public String version() { return BuildConfig.VERSION_NAME; }
        @Override public boolean nvrControl() { return com.miroir.core.Control.allowed("onvif"); }
        @Override public boolean motionDetection() { return motionActive(); }
        @Override public void restart() { restartAsked("over ONVIF"); }
        @Override public void clockSynced() {
            // In Diagnostics: which NVRs keep the phone in sync, once an hour each so daily syncs don't crowd it
            String from = onvifClient.get();
            long now = android.os.SystemClock.elapsedRealtime();
            Long last = clockSyncs.put(from, now);
            if (last == null || now - last >= 3_600_000) {
                ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Clock synced by an NVR at " + from);
            } else {
                clockSyncs.put(from, last);
            }
        }
        @Override public void setPaused(boolean on) { mainHandler.post(() -> pauseAsked(on, "over ONVIF")); }
        @Override public boolean cameraOn() { return camera != null; }
        // An NVR's camera commands go through Control, which lets them only while the phone allows it
        @Override public boolean torch() { com.miroir.core.CameraControl c = cameraControl(); return c != null && c.torch(); }
        @Override public boolean setTorch(boolean on) { com.miroir.core.CameraControl c = cameraControlFor("onvif"); return c != null && c.setTorch(on); }
        @Override public boolean autoFocus() { com.miroir.core.CameraControl c = cameraControl(); return c == null || c.autoFocus(); }
        @Override public void setAutoFocus(boolean on) { com.miroir.core.CameraControl c = cameraControlFor("onvif"); if (c != null) c.setAutoFocus(on); }
        @Override public float zoom() { com.miroir.core.CameraControl c = cameraControl(); return c != null ? c.zoom() : 0; }
        @Override public void setZoom(float z) { com.miroir.core.CameraControl c = cameraControlFor("onvif"); if (c != null) c.setZoom(z); }
        @Override public void zoomMove(float speed, long ms) { com.miroir.core.CameraControl c = cameraControlFor("onvif"); if (c != null) c.zoomMove(speed, ms); }
        @Override public void zoomStop() { com.miroir.core.CameraControl c = cameraControl(); if (c != null) c.zoomStop(); }
    };

    /** The camera's light, focus and zoom, when this build has them. */
    private static com.miroir.core.CameraControl cameraControl() { return com.miroir.core.Control.find(com.miroir.core.CameraControl.class); }

    /** The same for {@code source}, only while the phone lets it control. */
    private com.miroir.core.CameraControl cameraControlFor(String source) {
        return camera == null ? null : com.miroir.core.Control.to(source, com.miroir.core.CameraControl.class);
    }

    // ---- What NVRs control, kept while the stream runs ----
    private final MotionDetector motionDetector = new MotionDetector();
    private final Compositor.MotionListener motionListener = (on, changed, level, threshold) -> {
        if (changed) {
            onvifMotion(on);
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, on ? "Motion" : "Motion ended");
        }
        // The live level is only drawn on the app's screen: 4 broadcasts a second for nobody otherwise
        if (!changed && !MainActivity.shown) return;
        sendBroadcast(new Intent(ACTION_MOTION).setPackage(getPackageName())
            .putExtra(EXTRA_MOTION_NOW, on).putExtra(EXTRA_MOTION_LEVEL, level).putExtra(EXTRA_MOTION_THRESHOLD, threshold));
    };

    /** Motion as if the detector saw it, for debug builds' TestMotion; false if nothing streams. */
    static boolean testMotion(boolean on) {
        MiroirService s = live;
        if (s == null || !s.running) return false;
        s.motionListener.motion(on, true, on ? 1 : 0, 0.5f);
        return true;
    }
    private final com.miroir.core.Rtsp.Feed rtspFeed = new com.miroir.core.Rtsp.Feed() {
        @Override public boolean live() { return running; }
        @Override public com.miroir.core.Hub.Video awaitVideo(long ms) throws InterruptedException {
            long deadline = System.currentTimeMillis() + ms;
            boolean asked = false;
            while (System.currentTimeMillis() < deadline && running) {
                com.miroir.core.VideoCodec.Encoder s = sessionH264 ? h264 : null;
                if (s == null) { Thread.sleep(50); continue; }
                if (s.sps() == null) {
                    // An encoder that has nothing to start from needs a frame
                    if (!asked) {
                        Handler h = imageHandler;
                        if (h != null) h.post(MiroirService.this::requestH264Frame);
                        asked = true;
                    }
                    s.awaitFormat(Math.max(1, deadline - System.currentTimeMillis()));
                }
                if (s.config() != null) return new com.miroir.core.Hub.Video(s.config(), s.width(), s.height(), s.codecString());
            }
            return null;
        }
        @Override public int fps() {
            com.miroir.core.VideoCodec.Encoder s = h264;
            return s != null ? s.fps() : MiroirService.fps();
        }
        @Override public String audioCodec() { return audioRecord == null ? null : opus != null ? "opus" : pcm != null ? "L16" : null; }
        @Override public int audioRate() { return currentAudioRate; }
        @Override public int audioChannels() { return audioChannels.get(); }
        @Override public FanOut videoFeed() { return rtspVideo; }
        @Override public FanOut audioFeed() { return rtspAudio; }
        @Override public com.miroir.core.Login login() { return rtspLogin(); }
        @Override public AuthLimiter limiter() { return access().limiter(); }
        @Override public int viewerIn(String address, Map<String, String> headers) { return Viewers.add(address, headers, Viewers.RTSP); }
        @Override public void viewerOut(int id) { Viewers.remove(id); }
        @Override public void viewersChanged() {
            updateNotification();
            sendBroadcast(new Intent(ACTION_VIEWERS_CHANGED).setPackage(getPackageName()));
        }
        @Override public boolean soundOnly() { return soundOnly; }
    };
    private volatile boolean running = false;
    // Lets a newly created MainActivity see that a stream is already running
    private static volatile boolean streamActive = false;
    private volatile int    currentAudioBits = 16;
    private volatile int    currentAudioRate = 44100;
    private volatile int    currentAudioChannels;
    private volatile ViewerPage viewerPage;
    private volatile RemoteControl.Rights controlRights = RemoteControl.Rights.NONE;
    /** Made in onCreate, once this build's modules are known. */
    private RemoteControl.Session control = NO_CONTROL;
    private final RemoteControl.Host controlHost = new RemoteControl.Host() {
        @Override public void ask(int id, String who) { showControlRequest(id, who); }
        @Override public void askOver() { hideControlRequest(); }
        @Override public void changed() { onControlChanged(); }
        @Override public boolean cameraOn() { return cameraMode != 0 && camera != null; }
        @Override public boolean cameraOnly() { return cameraMode == Compositor.INSTEAD; }
        @Override public void camera(JSONObject m) { cameraFromViewer(m); }
    };

    /** The remote control, when this build has it. */
    static RemoteControl remoteControl() { return com.miroir.core.Control.find(RemoteControl.class); }

    /** A build without remote control: nobody may, ever. */
    private static final RemoteControl.Session NO_CONTROL = new RemoteControl.Session() {
        @Override public void setTv(boolean tv) {}
        @Override public void open(RemoteControl.Rights rights) {}
        @Override public void close() {}
        @Override public void shutdown() {}
        @Override public void setRights(RemoteControl.Rights rights) {}
        @Override public void stopControl() {}
        @Override public void setPaused(boolean on) {}
        @Override public void backendChanged() {}
        @Override public RemoteControl.Rights rights() { return RemoteControl.Rights.NONE; }
        @Override public boolean available() { return false; }
        @Override public String controllerName() { return null; }
        @Override public void answer(int id, boolean allow) {}
        @Override public void serve(java.io.InputStream in, OutputStream out, java.io.Closeable socket, String key, String who) {}
    };
    /** A viewer waiting for an answer, for MainActivity to ask about while it's on screen. */
    static final class ControlRequest {
        final int id;
        final String who;
        ControlRequest(int id, String who) { this.id = id; this.who = who; }
    }
    private static volatile ControlRequest controlRequest;
    static ControlRequest controlRequest() { return controlRequest; }

    private int    capWidth, capHeight, capDpi;
    // The size the virtual display draws the whole screen at: the stream's own, unless it is cropped
    private int    screenW, screenH;
    private int    savedResultCode;
    private Intent savedData;
    // Started from ACTION_START_CAMERA: the camera alone, nothing of the screen and no projection
    private static volatile boolean cameraOnly;
    // Started from ACTION_START_MIC: sound only, from the microphone, no projection
    private static volatile boolean micOnly;

    /** Nothing of the screen is captured: no projection to ask for or to lose. */
    private static boolean noScreen() { return cameraOnly || micOnly; }

    static boolean isCameraOnly() { return cameraOnly && streamActive; }

    static boolean isMicOnly() { return micOnly && streamActive; }
    private java.util.concurrent.ScheduledExecutorService ticker;
    private volatile int savedPort = 8080;
    private static volatile int servedPort = 8080;
    // When the imported certificate being served was installed, to notice a new one
    private volatile long servedCert;

    // Encoder state (imageHandler thread only). The newest image waits here until a
    // frame is due and a viewer is connected.
    private Image                 pendingImage;
    private int                   pendingW, pendingH;
    private long                  lastEncodeMs;
    private boolean               encodeScheduled;
    private Bitmap                encodeBmp, cropBmp;
    private android.graphics.Canvas cropCanvas;
    // Enough for the newest frame, one being encoded and a couple of viewers still sending older ones
    private final com.miroir.core.JpegFrames jpegFrames = new com.miroir.core.JpegFrames(4, 256 * 1024);
    private long frameSeq;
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
        // A Fold changes displays as its screen goes off: the stream keeps its shape, caught up once it's on
        if (!running || screenOff) return;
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
            if (w == lastKnownW && h == lastKnownH) {
                // Turned from one side to the other: same size, nothing to rebuild, but the camera turns
                if (compositor != null) rebuildExecutor.execute(this::turnCamera);
                return;
            }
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
                rebuildExecutor.submit(() -> safeRebuild(w, h, false));
            }
        } catch (Exception e) {
            ErrorReporter.get().error(ErrorReporter.Source.DISPLAY_CHANGE,
                "onDisplayChanged error: " + e.getMessage(), e);
        }
    }

    public static void setHttpsEnabled(boolean on)  { httpsEnabled.set(on); }
    public static boolean isStreamActive()          { return streamActive; }
    static int viewers()                            { return shownViewers; }
    static int framesEncoded()                      { return framesEncoded.get(); }
    /** The running service's remote control, for the app to tell who has it. */
    private static volatile RemoteControl.Session liveControl;
    /** The address of whoever has remote control, as the viewer list shows it, or null. */
    static String controllerNow() {
        RemoteControl.Session c = liveControl;
        return c != null ? c.controllerName() : null;
    }
    /** The quality in use, or -1 when it doesn't adjust by itself. */
    static int autoQualityNow()                     { return streamActive && autoQuality.get() ? liveQuality.get() : -1; }
    /** While auto quality runs: the share of the screen and the frame rate it uses now, or -1. */
    static int autoPercentNow()                     { return streamActive && autoQuality.get() && !sizePx ? percentNow() : -1; }
    static int autoFpsNow()                         { return streamActive && autoQuality.get() ? liveFps.get() : -1; }
    /** The cameras, when this build has them. */
    static com.miroir.core.Camera cameraModule() {
        return com.miroir.core.Modules.first(com.miroir.core.Camera.class);
    }

    /** The lenses an app may use; none in a build without the cameras. */
    static java.util.List<com.miroir.core.Camera.Lens> lenses(Context c) {
        com.miroir.core.Camera m = cameraModule();
        return m != null ? m.lenses(c) : java.util.Collections.emptyList();
    }

    /** The JPEG encoder, when this build has it. */
    static com.miroir.core.ImageCodec jpegCodec() {
        return com.miroir.core.Modules.first(com.miroir.core.ImageCodec.class);
    }

    /** H.264 as chosen, or the only picture codec this build has. */
    private boolean h264Session() {
        if (soundOnly || h264Codec() == null) return false;
        return jpegCodec() == null || encoderChosen();
    }

    /** The setting names a picture encoder (H.264...), not the JPEG frames of MJPEG. */
    static boolean encoderChosen() {
        for (com.miroir.core.VideoCodec c : com.miroir.core.Modules.of(com.miroir.core.VideoCodec.class)) if (c.id().equals(videoCodec.get())) return true;
        return false;
    }

    /** The picture encoder {@code id} ("h264", "h265"), if installed and this phone has it. */
    static com.miroir.core.VideoCodec codec(String id) {
        for (com.miroir.core.VideoCodec c : com.miroir.core.Modules.of(com.miroir.core.VideoCodec.class)) {
            if (c.id().equals(id) && c.available()) return c;
        }
        return null;
    }

    /** The picture encoder the setting names by id, or this build's first; null without any. */
    static com.miroir.core.VideoCodec h264Codec() {
        java.util.List<com.miroir.core.VideoCodec> all = com.miroir.core.Modules.of(com.miroir.core.VideoCodec.class);
        for (com.miroir.core.VideoCodec c : all) if (c.id().equals(videoCodec.get())) return c;
        return all.isEmpty() ? null : all.get(0);
    }

    /** What the H.264 encoder would get for this quality; 0 without one. */
    static int h264Bitrate(int width, int height, int fps, int quality) {
        com.miroir.core.VideoCodec c = h264Codec();
        return c != null ? c.bitrateFor(width, height, fps, quality) : 0;
    }

    /** The H.264 profile the encoder makes now, or null when it isn't running or hasn't settled. */
    static String h264ProfileNow() {
        MiroirService m = live;
        com.miroir.core.VideoCodec.Encoder s = m != null && streamActive ? m.h264 : null;
        return s != null ? s.profileNow() : null;
    }
    // Auto quality changes only what each module says it takes (Module.tuned): the map draws the same
    private static int quality()                    { return autoQuality.get() && tunes(pictureCodec(), com.miroir.core.Tuned.QUALITY) ? liveQuality.get() : jpegQuality.get(); }
    private static int fps()                        { return autoQuality.get() && tunes(pictureCodec(), com.miroir.core.Tuned.FRAME_RATE) ? liveFps.get() : targetFps.get(); }
    /** A camera's own frames a second */
    private static int cameraFps()                  { return autoQuality.get() && tunes("camera", com.miroir.core.Tuned.FRAME_RATE) ? liveFps.get() : targetFps.get(); }
    private static String pictureCodec() {
        if (encoderChosen()) return videoCodec.get();
        com.miroir.core.ImageCodec j = jpegCodec();
        return j != null ? j.id() : "jpeg";
    }

    static boolean tunes(String module, int what) {
        com.miroir.core.Module m = com.miroir.core.Modules.find(module);
        return m != null && (m.tuned() & what) != 0;
    }
    /**
     * The time between frames: the one typed below a frame a second, or the frame rate's. Below
     * one a second is MJPEG's: H.264 stays at 1, as players and NVRs take a silent stream for a dead one
     */
    static long frameMs()                           { return frameMs(slowFrameMs.get(), encoderChosen(), fps()); }

    static long frameMs(int slow, boolean h264, int fps) { return slow > 0 && !h264 ? slow : 1000L / Math.max(1, fps); }
    /** The share of the screen streamed now, auto quality's or the setting. */
    private static int percentNow() {
        int p = autoQuality.get() && tunes("screen", com.miroir.core.Tuned.SIZE) ? Math.min(sizePercent, livePercent.get()) : sizePercent;
        return fitOn() ? Math.min(p, fitPercent) : p;
    }

    /** Fitting the largest viewer: MJPEG only, as H.264 would start again at each size. */
    private static boolean fitOn() {
        return autoQuality.get() && fitViewer.get() && !sizePx && !encoderChosen() && (autoLocks & AutoQuality.SIZE) == 0
            && tunes("screen", com.miroir.core.Tuned.SIZE);
    }

    /** Sizes the capture to the largest viewer, when that changed. */
    private void refit() {
        synchronized (fit) {
            if (!fitOn()) {
                fit.reset();
                fitPercent = 100;
                return;
            }
            int before = percentNow();
            fitPercent = fit.percent(sizePercent, android.os.SystemClock.uptimeMillis());
            if (percentNow() == before) return;
        }
        ErrorReporter.get().info(ErrorReporter.Source.IMAGE_ENCODE, "Fitting the largest viewer: " + percentNow() + "%");
        rebuildAtScreenSize();
        sendBroadcast(new Intent(ACTION_VIEWERS_CHANGED).setPackage(getPackageName()));
    }

    /** What a page said of how big it draws the picture: {@code fit=<w>x<h>x<ratio>}, or {@code fit=full}. */
    private void heardFit(String query) {
        String view = queryValue(query, "view"), said = queryValue(query, "fit");
        if (view == null || said == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        if ("full".equals(said)) fit.full(view, now);
        else {
            String[] p = said.split("x");
            if (p.length != 3) return;
            try {
                int w = Integer.parseInt(p[0]), h = Integer.parseInt(p[1]);
                // A frame from before the last size change says nothing of this one
                if (!(w == capWidth && h == capHeight || w == capHeight && h == capWidth)) return;
                fit.need(view, percentNow(), Double.parseDouble(p[2]), now);
            } catch (NumberFormatException e) {
                return;
            }
        }
        refit();
    }

    static String queryValue(String query, String name) {
        if (query == null) return null;
        for (String p : query.split("&")) if (p.startsWith(name + "=")) return p.substring(name.length() + 1);
        return null;
    }

    /**
     * What auto quality can't change whatever the locks say: a size in pixels was asked for as it
     * is, and an H.264 encoder takes its frame rate only when it starts.
     */
    static int forcedLocks(boolean sizePx, boolean h264, boolean slow) {
        // Below a frame a second there's nothing slower to go to
        return (sizePx ? AutoQuality.SIZE : 0) | (h264 || slow ? AutoQuality.FPS : 0);
    }

    /** Hands the settings to auto quality. Call holding {@code auto}. */
    private void autoLimits() {
        auto.setLimits(jpegQuality.get(), sizePercent, targetFps.get(),
            autoLocks | forcedLocks(sizePx, encoderChosen(), slowFrameMs.get() > 0));
        // Off, it keeps nothing from before: turned on later, it starts from the settings
        if (!autoQuality.get()) auto.reset();
        liveQuality.set(auto.quality());
        livePercent.set(auto.percent());
        liveFps.set(auto.fps());
    }
    static int port()                               { return servedPort; }
    public static boolean isHttpsEnabled()          { return httpsEnabled.get(); }
    public static boolean isPaused()                { return paused.get(); }
    /** A camera with a light is in the stream, so the app and the notification offer it */
    public static boolean lightOffered()            { return lightOffered; }
    public static boolean lightOn()                 { return lightOn; }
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
        com.miroir.core.Modules.install(AppModules.create(this));
        RemoteControl remote = remoteControl();
        if (remote != null) control = remote.session(controlHost);
        liveControl = control;
        live = this;
        ErrorReporter.get().init(this);
        ErrorReporter.get().setSsePusher(this::pushSseEvent);
        com.miroir.core.CameraControl cc = cameraControl();
        if (cc != null) cc.setListener(this::pushCameraState);
        createNotificationChannel();
        control.setTv(AdaptiveLayout.isTv(this));
        displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        captureExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "CaptureStart");
            t.setDaemon(true);
            return t;
        });
        rebuildExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "DisplayRebuild");
            t.setDaemon(true);
            rebuildThread = t;
            return t;
        });
        ticker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "Ticker");
            t.setDaemon(true);
            return t;
        });
        ticker.scheduleWithFixedDelay(this::checkCertificate, CERT_CHECK_S, CERT_CHECK_S, TimeUnit.SECONDS);
        ticker.scheduleWithFixedDelay(this::lookAtViewers, AUTO_LOOK_S, AUTO_LOOK_S, TimeUnit.SECONDS);
        installModules();
    }

    /** The build's modules, attached to this service. */
    void installModules() {
        com.miroir.core.Modules.install(AppModules.create(this));
        for (com.miroir.core.Module m : com.miroir.core.Modules.all()) m.attach(hub);
        formats = com.miroir.core.Modules.of(com.miroir.core.Format.class);
        java.util.List<com.miroir.core.Browsers> pages = com.miroir.core.Modules.of(com.miroir.core.Browsers.class);
        browsers = pages.isEmpty() ? null : pages.get(0);
        rawSounds = com.miroir.core.Modules.of(com.miroir.core.RawSound.class);
        videoListeners = com.miroir.core.Modules.of(com.miroir.core.VideoListener.class);
        soundListeners = com.miroir.core.Modules.of(com.miroir.core.SoundListener.class);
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

        if (ACTION_LIGHT.equals(action)) {
            if (running) toggleLight();
            return START_NOT_STICKY;
        }

        if (ACTION_PAUSE.equals(action) || ACTION_RESUME.equals(action)) {
            // Only meaningful for a running session; otherwise leave the service alone
            if (running) setPaused(ACTION_PAUSE.equals(action));
            return START_NOT_STICKY;
        }

        if (ACTION_CAST.equals(action) || ACTION_CAST_STOP.equals(action)) {
            if (!Light.ON) castWhenRunning(intent, 30);
            return START_NOT_STICKY;
        }

        if (ACTION_SETTINGS.equals(action)) {
            // After a start that's still under way, and never alongside a rebuild
            captureExecutor.execute(() -> rebuildExecutor.execute(() -> applySettings(intent)));
            return START_NOT_STICKY;
        }

        if (action != null && action.startsWith("com.miroir.ACTION_CONTROL_")) {
            if (running) onControlAction(action, intent);
            return START_NOT_STICKY;
        }

        // Before the type is picked: a camera-only start must never claim screen capture
        if (ACTION_START.equals(action)) { cameraOnly = false; micOnly = false; }
        else if (ACTION_START_CAMERA.equals(action)) { cameraOnly = !Light.ON; micOnly = false; }
        else if (ACTION_START_MIC.equals(action)) { cameraOnly = false; micOnly = hasMic(); }
        try {
            goForeground(savedPort > 0 ? savedPort : 8080);
        } catch (RuntimeException e) {
            // Android refuses the camera type while the app can't use the camera (Android 14+ throws)
            ErrorReporter.get().error(ErrorReporter.Source.CAMERA,
                "Android wouldn't let the stream start: " + e.getMessage(), e);
            sendBroadcast(new Intent(ACTION_STOPPED).setPackage(getPackageName()));
            stopSelf();
            return START_NOT_STICKY;
        }

        if (intent == null) {
            ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "onStartCommand received null intent");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action) || (ACTION_START_CAMERA.equals(action) && !Light.ON) || (ACTION_START_MIC.equals(action) && micOnly)) {
            boolean screen = ACTION_START.equals(action);
            savedResultCode = screen ? intent.getIntExtra(EXTRA_RESULT_CODE, android.app.Activity.RESULT_CANCELED) : 0;
            savedData       = screen ? intent.getParcelableExtra(EXTRA_DATA) : null;
            savedPort       = intent.getIntExtra(EXTRA_PORT, 8080);
            if (screen && (savedResultCode == android.app.Activity.RESULT_CANCELED || savedData == null)) {
                ErrorReporter.get().error(ErrorReporter.Source.PERMISSION,
                    "Screen capture permission was denied or the system did not return a valid token.");
                stopSelf();
                return START_NOT_STICKY;
            }
            readPicture(intent);
            readSound(intent);
            // Light has none of these, whatever is stored or sent
            httpsEnabled.set(!Light.ON && intent.getBooleanExtra(EXTRA_HTTPS, false));
            httpsUserCert.set(!Light.ON && intent.getBooleanExtra(EXTRA_HTTPS_USER_CERT, false));
            mdnsEnabled.set(!Light.ON && intent.getBooleanExtra(EXTRA_MDNS, true));
            readNetworks(intent);
            browsersEnabled.set(Light.ON || intent.getBooleanExtra(EXTRA_BROWSERS, true));
            directLinks.set(Light.ON || intent.getBooleanExtra(EXTRA_DIRECT_LINKS, true));
            onvifEnabled.set(!Light.ON && intent.getBooleanExtra(EXTRA_ONVIF, false));
            servedPort = savedPort;
            servedCert = certStamp();
            setAuthMode(parseAuthMode(intent.getStringExtra(EXTRA_AUTH_MODE)));
            setRequiredPin(intent.getStringExtra(EXTRA_PIN));
            setBasicCredentials(intent.getStringExtra(EXTRA_BASIC_USER), intent.getStringExtra(EXTRA_BASIC_PASS));

            controlRights = Light.ON ? RemoteControl.Rights.NONE : RemoteControl.Rights.parse(intent.getStringExtra(EXTRA_CONTROL));
            final boolean keepAwake = intent.getBooleanExtra(EXTRA_KEEP_AWAKE, true);
            final int     resultCode = savedResultCode;
            final Intent  data       = savedData;
            final int     port       = savedPort;

            goForeground(savedPort);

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

    private static void readPicture(Intent i) {
        jpegQuality.set(i.getIntExtra(EXTRA_QUALITY, 70));
        soundOnly = micOnly || canRecordSound() && i.getBooleanExtra(EXTRA_SOUND_ONLY, false);
        avMode = AV_SYNC.equals(i.getStringExtra(EXTRA_AV_MODE)) ? AV_SYNC : AV_LOW_DELAY;
        autoQuality.set(i.getBooleanExtra(EXTRA_AUTO_QUALITY, false));
        autoLocks = i.getIntExtra(EXTRA_AUTO_LOCKS, 0);
        fitViewer.set(i.getBooleanExtra(EXTRA_FIT_VIEWER, false));
        shareDiagnostics = i.getBooleanExtra(EXTRA_SHARE_DIAGNOSTICS, false);
        frontApp = !Light.ON && i.getBooleanExtra(EXTRA_FRONT_APP, false);
        // Without screen capture there's only the camera to show, until the app starts one with it
        cameraMode   = Light.ON ? 0 : cameraOnly ? Compositor.INSTEAD : i.getIntExtra(EXTRA_CAMERA, 0);
        cameraLens   = String.valueOf(i.getStringExtra(EXTRA_CAMERA_LENS));
        cameraFront  = i.getBooleanExtra(EXTRA_CAMERA_FRONT, false);
        cameraLens2  = String.valueOf(i.getStringExtra(EXTRA_CAMERA_LENS2)).replace("null", "");
        targetFps.set(i.getIntExtra(EXTRA_FPS, 24));
        slowFrameMs.set(Math.max(0, Math.min(100_000, i.getIntExtra(EXTRA_FRAME_MS, 0))));
        com.miroir.core.VideoCodec vc = h264Codec();
        String profile = vc != null ? vc.parseProfile(i.getStringExtra(EXTRA_H264_PROFILE)) : null;
        h264Profile.set(profile != null ? profile : com.miroir.core.VideoCodec.AUTO);
        maxWidth.set(i.getIntExtra(EXTRA_MAX_WIDTH, 1280));
        maxHeight.set(i.getIntExtra(EXTRA_MAX_HEIGHT, 720));
        sizePx = i.getBooleanExtra(EXTRA_SIZE_PX, false);
        sizePercent = Math.max(10, Math.min(100, i.getIntExtra(EXTRA_SIZE_PERCENT, 100)));
        exactSize = sizePx && i.getBooleanExtra(EXTRA_EXACT_SIZE, false);
        browsersEnabled.set(Light.ON || i.getBooleanExtra(EXTRA_BROWSERS, true));
        directLinks.set(Light.ON || i.getBooleanExtra(EXTRA_DIRECT_LINKS, true));
        onvifEnabled.set(!Light.ON && i.getBooleanExtra(EXTRA_ONVIF, false));
        motionEnabled.set(!Light.ON && i.getBooleanExtra(EXTRA_MOTION, false));
        motionSensitivity = Math.max(1, Math.min(100, i.getIntExtra(EXTRA_MOTION_SENSITIVITY, 50)));
        motionHoldS = Math.max(1, Math.min(600, i.getIntExtra(EXTRA_MOTION_HOLD, 5)));
        com.miroir.core.Control.allow("onvif", i.getBooleanExtra(EXTRA_NVR_CONTROL, true));
        // Light has no compositor, and no kinds to draw with
        videoMods.load(i.getStringExtra(EXTRA_VIDEO_MODS));
        // What the chain's crops leave of the screen sizes the stream
        crop = Light.ON ? Crop.NONE : Crop.chain(videoMods.fromSource());
        RemoteControl remote = remoteControl();
        boolean[] flips = com.miroir.core.Composer.flips(videoMods.fromSource());
        // A quarter turn swaps the stream's width and height
        turned = !Light.ON && flips[2];
        if (remote != null) remote.setFlip(flips[0], flips[1], flips[2]);
        rtspEnabled.set(!Light.ON && i.getBooleanExtra(EXTRA_RTSP, false));
        String url = i.getStringExtra(EXTRA_RTMP_URL), key = i.getStringExtra(EXTRA_RTMP_KEY);
        rtmpUrl = url != null ? url.trim() : "";
        rtmpKey = key != null ? key.trim() : "";
        rtmpEnabled.set(!Light.ON && i.getBooleanExtra(EXTRA_RTMP, false) && !rtmpUrl.isEmpty());
        whipUrl = nonNull(i.getStringExtra(EXTRA_WHIP_URL));
        whipToken = nonNull(i.getStringExtra(EXTRA_WHIP_TOKEN));
        whipEnabled.set(!Light.ON && i.getBooleanExtra(EXTRA_WHIP, false) && !whipUrl.isEmpty());
        pushes = Light.ON ? java.util.Collections.emptyMap() : readPushes(i.getStringExtra(EXTRA_PUSHES));
        String asked = i.getStringExtra(EXTRA_VIDEO_CODEC);
        userH264 = false;
        askedEncoder = null;
        for (com.miroir.core.VideoCodec c : com.miroir.core.Modules.of(com.miroir.core.VideoCodec.class)) {
            if (c.id().equals(asked) && c.available()) {
                userH264 = true;
                askedEncoder = c.id();
            }
        }
        // RTSP and Cast TVs only take H.264, so it takes the whole stream there
        videoCodec.set(wantedCodec());
    }

    private static void readSound(Intent i) {
        audioEnabled.set(i.getBooleanExtra(EXTRA_AUDIO, true));
        audioCodec.set(CODEC_OPUS.equals(i.getStringExtra(EXTRA_AUDIO_CODEC)) ? CODEC_OPUS : CODEC_PCM);
        audioSampleRate.set(i.getIntExtra(EXTRA_AUDIO_SR, 44100));
        audioChannels.set(i.getIntExtra(EXTRA_AUDIO_CH, 2));
        audioEncoding.set(i.getIntExtra(EXTRA_AUDIO_ENC, android.media.AudioFormat.ENCODING_PCM_16BIT));
        // Changed in place, the recording goes on
        String chain = i.getStringExtra(EXTRA_AUDIO_MODS);
        if (!java.util.Objects.equals(chain, audioModsSent)) {
            audioMods.load(chain);
            audioModsSent = chain;
            ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE, "Audio mods: " + audioMods.describe());
        }
        String src = i.getStringExtra(EXTRA_SOUND_SOURCE);
        soundSource = SoundEnds.MIC.equals(SoundEnds.parseSource(src)) ? SoundEnds.MIC : SoundEnds.PHONE;
    }

    private static String pictureShape() {
        return (sizePx ? maxWidth + "x" + maxHeight : percentNow() + "%") + (exactSize ? " exact " : " ") + videoCodec
            + " crop " + crop + (turned ? " turned" : "") + (soundOnly ? " sound only" : "");
    }

    private static String sound() {
        return !audioEnabled.get() ? "off" : (CODEC_OPUS.equals(audioCodec.get()) ? "opus " + audioChannels
            : audioSampleRate + " " + audioChannels + " " + audioEncoding) + " " + soundSource
            // A microphone step on or off records the microphone beside the phone's sound, or stops
            + (takesMic(audioMods) ? " mic steps" : "");
    }

    private static String logins() {
        switch (authMode.get()) {
            case PIN:   return "pin " + requiredPin;
            case BASIC: return "basic " + basicUser + ":" + basicPass;
            default:    return "";
        }
    }

    /** Looks at the file the certificate follows, if any: not every app announces changes to its files. */
    private void checkCertificate() {
        if (Light.ON || !running || !httpsEnabled.get() || !httpsUserCert.get()) return;
        String problem = access().certificateProblem();
        boolean changed = access().refreshCertificate(this);
        if (changed) {
            rebuildExecutor.execute(() -> {
                if (running) moveServer(savedPort, httpsEnabled.get(), httpsUserCert.get());
            });
        } else if (java.util.Objects.equals(problem, access().certificateProblem())) {
            return;
        }
        sendBroadcast(new Intent(ACTION_CERT_CHANGED).setPackage(getPackageName()));
    }

    private long certStamp() { return !Light.ON && httpsUserCert.get() ? access().certificateChanged(this) : 0; }

    /** Runs on rebuildExecutor. Only what changed is touched, so viewers notice as little as possible. */
    private void applySettings(Intent i) {
        if (!running) return;

        String oldShape = pictureShape();
        boolean wasSoundOnly = soundOnly;
        String oldAv = avMode;
        int oldFps = fps(), oldQuality = quality();
        String oldProfile = h264Profile.get();
        int oldCamera = cameraMode;
        String oldLens = cameraLens + cameraFront + cameraLens2;
        readPicture(i);
        synchronized (auto) {
            autoLimits();
        }
        // H.264 encoders take their frame rate when they start; a new quality they take any time
        if (!pictureShape().equals(oldShape) || (sessionH264 && (fps() != oldFps || !h264Profile.get().equals(oldProfile)))) {
            DisplayMetrics m = new DisplayMetrics();
            Display d = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
            if (d != null) {
                d.getRealMetrics(m);
                safeRebuild(m.widthPixels, m.heightPixels, true);
                if (!running) return;
            }
        } else if (quality() != oldQuality) {
            setBitrate();
        }
        boolean lensChanged = cameraMode != 0 && oldCamera != 0 && !oldLens.equals(cameraLens + cameraFront + cameraLens2);
        if (!oldLens.equals(cameraLens + cameraFront + cameraLens2)) secondFailed = false;
        syncCompositor();
        // The viewer page swaps the picture for its player, or back; or picks its other player
        if (soundOnly != wasSoundOnly || !avMode.equals(oldAv)) pushSseEvent(sessionJson(sessionId.get()));
        if (lensChanged && camera != null) openCamera();
        if ((oldCamera == 0) != (cameraMode == 0) && screenOff) screenChanged();
        Compositor c = compositor;
        if (c != null) {
            c.setMode(cameraMode);
            c.setFrameMs(frameMs());
            com.miroir.core.Camera.Feed cam = camera;
            if (cam != null) cam.setFps(cameraFps());
            turnCamera();
        }
        if (oldCamera != cameraMode) {
            control.backendChanged();
            if (oldCamera != 0 && cameraMode != 0) ErrorReporter.get().info(ErrorReporter.Source.CAMERA,
                cameraMode == Compositor.INSTEAD ? "Camera instead of the screen" : "Camera on top of the screen");
        }
        // The date stamp may have changed in the app
        pushCameraState();

        String oldSound = sound();
        readSound(i);
        if (!sound().equals(oldSound) && canRecordSound()) {
            stopAudioCapture();
            if (audioEnabled.get()) {
                // Sound turned on while streaming: the service says it records, for when the app is behind
                goForeground(savedPort);
                startAudioCapture();
            }
            pushSseEvent(sessionJson(sessionId.get()));
        }

        if (i.getBooleanExtra(EXTRA_KEEP_AWAKE, true)) acquireWakeLock(); else releaseWakeLock();

        String oldLogins = logins();
        setRequiredPin(i.getStringExtra(EXTRA_PIN));
        setBasicCredentials(i.getStringExtra(EXTRA_BASIC_USER), i.getStringExtra(EXTRA_BASIC_PASS));
        setAuthMode(parseAuthMode(i.getStringExtra(EXTRA_AUTH_MODE)));
        // Whoever is watching got in with the old PIN or login, or without any
        if (!logins().equals(oldLogins) && authMode.get() != AuthMode.NONE) disconnectViewers();

        // Viewers who came in through a network that's now off go; the rest come back by themselves
        if (readNetworks(i)) disconnectViewers();

        boolean moved = moveServer(i.getIntExtra(EXTRA_PORT, savedPort), i.getBooleanExtra(EXTRA_HTTPS, false),
            i.getBooleanExtra(EXTRA_HTTPS_USER_CERT, false));
        if (!running) return;

        boolean name = i.getBooleanExtra(EXTRA_MDNS, true);
        if (mdnsEnabled.getAndSet(name) != name || (moved && name)) {
            if (mdns != null) { mdns.stop(); mdns = null; }
            if (name) startMdns(savedPort);
        }
        syncRtsp();
        browsersEnabled.set(Light.ON || i.getBooleanExtra(EXTRA_BROWSERS, true));
        directLinks.set(Light.ON || i.getBooleanExtra(EXTRA_DIRECT_LINKS, true));
        onvifEnabled.set(!Light.ON && i.getBooleanExtra(EXTRA_ONVIF, false));
        syncOnvif();
        syncPush();
        updateNotification();
        // Stopped meanwhile: nothing started above may outlive the stream
        if (!running) stopCapture();
    }

    /** Takes the networks viewers may use from the app. Returns whether that turns away anyone it let in before. */
    private boolean readNetworks(Intent i) {
        return gate.set(NetworkGate.parseOrDefault(i.getStringExtra(EXTRA_NETWORKS)), i.getBooleanExtra(EXTRA_INTERNET, false));
    }

    /** Ends every viewer's connections, control included. Pages come back by themselves if they still may. */
    private void disconnectViewers() {
        closeClients();
        for (com.miroir.core.Format f : formats) f.closeAll();
        if (rtsp != null) rtsp.closeClients();
        RemoteControl.Rights rights = control.rights();
        control.close();
        control.open(rights);
        if (paused.get()) control.setPaused(true);
    }

    /** Counts what it sends, for the stats. */
    private static final class ViewerStream extends DeadlineStream {
        ViewerStream(Socket socket, int size) throws IOException {
            super(socket, size);
        }
        @Override public synchronized void write(byte[] b, int off, int len) throws IOException {
            super.write(b, off, len);
            bytesSent.addAndGet(len);
        }
        @Override public synchronized void write(int b) throws IOException {
            super.write(b);
            bytesSent.incrementAndGet();
        }
    }

    private void closeClients() {
        closeJpegViewers();
        com.miroir.core.Browsers b = browsers;
        if (b != null) b.closeAll();
        for (com.miroir.core.RawSound r : rawSounds) r.closeAll();
        Viewers.clear();
    }

    /** Never on the calling thread: closing an HTTPS connection sends a goodbye, which can block too. */
    private static void hangUp(List<OutputStream> viewers) {
        for (OutputStream os : viewers) {
            Thread thread = new Thread(() -> { try { os.close(); } catch (IOException ignored) {} }, "HangUp");
            thread.setDaemon(true);
            thread.start();
        }
    }

    /** The port the stream moved away from last, which can stay busy for a moment. */
    private int leftPort;

    /** Runs on rebuildExecutor. Returns whether the stream now has another address or certificate. */
    private boolean moveServer(int port, boolean https, boolean userCert) {
        if (Light.ON) { https = false; userCert = false; }
        int oldPort = savedPort;
        boolean oldHttps = httpsEnabled.get(), oldUserCert = httpsUserCert.get();
        httpsUserCert.set(userCert);
        long cert = certStamp();
        if (port == oldPort && https == oldHttps && userCert == oldUserCert && cert == servedCert) return false;
        httpsEnabled.set(https);
        ServerSocket old = serverSocket;
        ServerSocket fresh = null;
        try {
            // The same port can only be taken once it's free, another one is tried first
            if (port == oldPort && old != null) old.close();
            fresh = port == oldPort || port == leftPort ? reopenServer(port) : openServer(port);
        } catch (Exception e) {
            httpsEnabled.set(oldHttps);
            httpsUserCert.set(oldUserCert);
            ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER, serverFailureMessage(port, e), e);
            if (port == oldPort) {
                try {
                    fresh = reopenServer(oldPort);
                    serverSocket = fresh;
                    acceptLoop(fresh);
                } catch (Exception again) {
                    ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER, serverFailureMessage(oldPort, again), again);
                    abortSession();
                    return false;
                }
            }
            sendBroadcast(new Intent(ACTION_ADDRESS_KEPT).setPackage(getPackageName()));
            return false;
        }
        serverSocket = fresh;
        if (port != oldPort) leftPort = oldPort;
        savedPort = servedPort = port;
        servedCert = cert;
        acceptLoop(fresh);
        // Pages still hear this on their old connection, then go to the new address
        pushSseEvent("{\"type\":\"moved\",\"from\":" + oldPort + ",\"port\":" + port + ",\"https\":" + https + "}");
        try { Thread.sleep(400); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (port != oldPort && old != null) { try { old.close(); } catch (IOException ignored) {} }
        disconnectViewers();
        return true;
    }

    /** The phone's screen is off: nothing new comes from it, only its last, stale picture. */
    private volatile boolean screenOff;
    private boolean screenWatched;
    private final android.content.BroadcastReceiver screenReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            setScreenOff(Intent.ACTION_SCREEN_OFF.equals(intent.getAction()));
        }
    };

    private void watchScreen(boolean on) {
        if (on == screenWatched) return;
        screenWatched = on;
        if (on) {
            android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_SCREEN_ON);
            androidx.core.content.ContextCompat.registerReceiver(this, screenReceiver, f, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            screenOff = pm != null && !pm.isInteractive();
        } else {
            try { unregisterReceiver(screenReceiver); } catch (IllegalArgumentException ignored) {}
            screenOff = false;
        }
    }

    /** Nothing to show: the screen is off and no camera stands in for it. */
    private boolean blank() { return screenOff && cameraMode == 0; }

    private String screenJson() { return "{\"type\":\"screen\",\"off\":" + blank() + "}"; }

    private void setScreenOff(boolean off) {
        if (screenOff == off || !running) return;
        screenOff = off;
        ErrorReporter.get().info(ErrorReporter.Source.DISPLAY_CHANGE, off ? "Screen off" : "Screen on");
        Compositor c = compositor;
        if (c != null) c.setScreenOff(off);
        screenChanged();
        Handler h = imageHandler;
        if (!off && h != null) {
            h.post(this::checkDisplaySize);
            h.postDelayed(displayRecheck, 300);
            h.postDelayed(displayRecheck, 1500);
        }
    }

    /** What viewers see as the screen or the camera comes and goes. */
    private void screenChanged() {
        pushSseEvent(screenJson());
        Handler h = imageHandler;
        if (h == null) return;
        boolean blank = blank();
        h.post(() -> {
            if (paused.get()) return;
            dropPendingImage();
            if (blank) {
                publishCard(R.string.screen_off_title, R.string.screen_off_subtitle, false);
            } else {
                latestFrame.set(null);
                encodePendingOrRequestFrame();
            }
        });
    }

    private void startCapture(int port, int resultCode, Intent data, boolean keepAwake) {
        if (running || mediaProjection != null) {
            ErrorReporter.get().info(ErrorReporter.Source.SCREEN_CAPTURE,
                "New capture grant received, replacing the running session");
            stopCapture();
        }
        if (keepAwake) acquireWakeLock();
        running = true;
        watchScreen(true);
        streamActive = true;
        control.open(controlRights);
        holdWireless(controlRights);
        // The tile class can't even load before Android 7, so check here rather than inside it
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) MiroirTileService.requestUpdate(this);
        int sid = sessionId.incrementAndGet();
        sessionH264 = h264Session();
        synchronized (auto) {
            autoLimits();
            auto.reset();
            liveQuality.set(auto.quality());
            livePercent.set(auto.percent());
            liveFps.set(auto.fps());
        }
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

        if (!noScreen()) try {
            com.miroir.core.Screen found = com.miroir.core.Modules.first(com.miroir.core.Screen.class);
            if (found == null) throw new IllegalStateException("this build has no screen capture");
            screen = found.open(this, resultCode, data, () -> {
                ErrorReporter.get().warn(ErrorReporter.Source.SCREEN_CAPTURE,
                    "MediaProjection stopped by system");
                stopCapture();
                sendBroadcast(new Intent(ACTION_STOPPED).setPackage(getPackageName()));
                stopSelf();
            }, imageHandler);
            mediaProjection = screen.projection();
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

        // The camera first, so the display is made drawing into the compositor. Made on the stream
        // and moved after, it lets go of the stream in the system's own time, and cut the
        // compositor off from it: a black stream
        syncCompositor();
        if (cameraOnly) {
            ErrorReporter.get().info(ErrorReporter.Source.CAMERA, "Camera alone, without screen capture");
        } else if (micOnly) {
            ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE, "Microphone alone, without screen capture");
        } else try {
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
        if (mdnsEnabled.get()) startMdns(port);
        syncRtsp();
        syncOnvif();
        syncPush();
        watchNetworks(true);

        if (audioEnabled.get() && canRecordSound()) {
            startAudioCapture();
        } else if (audioEnabled.get()) {
            ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE,
                "Audio requires Android 10+ (current API=" + Build.VERSION.SDK_INT + ")");
        }

        pushSseEvent(sessionJson(sid));
        ErrorReporter.get().info(ErrorReporter.Source.SCREEN_CAPTURE,
            "Session " + sid + ": " + capWidth + "x" + capHeight + " @" + fps() + "fps"
                + (sessionH264 ? " H.264" : " MJPEG") + (opus != null ? ", Opus" : ""));
    }

    /** Session details for the viewer page, including which endpoints to use. */
    private String sessionJson(int sid) {
        return "{\"type\":\"session\",\"id\":" + sid + "," + sizeJson()
            + ",\"video\":\"" + (soundOnly ? "none" : sessionH264 ? CODEC_H264 : CODEC_MJPEG) + "\""
            // An encoded picture in H.265: the page checks the browser can play it
            + (sessionH264 && !soundOnly && !CODEC_H264.equals(sessionEncoder()) ? ",\"hevc\":true" : "")
            + ",\"audio\":\"" + (opus != null ? CODEC_OPUS : audioRecord != null ? CODEC_PCM : "none") + "\""
            + ",\"av\":\"" + avMode + "\"}";
    }

    /** The stream's size and the phone's, which the page needs to tell the picture from its black bars. */
    private String sizeJson() {
        DisplayMetrics m = new DisplayMetrics();
        Display d = displayManager != null ? displayManager.getDisplay(Display.DEFAULT_DISPLAY) : null;
        if (d != null) d.getRealMetrics(m);
        return "\"w\":" + streamWidth.get() + ",\"h\":" + streamHeight.get()
            + ",\"sw\":" + m.widthPixels + ",\"sh\":" + m.heightPixels;
    }

    private void pushSize() { pushSseEvent("{\"type\":\"orient\"," + sizeJson() + "}"); }

    int viewerCount() {
        return rtspVideo.size() + formatViewers() + pushers.size();
    }

    /** Viewers of the JPEGs (MJPEG): what keeps the JPEG encoder going. */
    private int jpegViewers() {
        int n = 0;
        for (com.miroir.core.Format f : formats) if (f.carries().contains("jpeg")) n += f.viewers();
        return n;
    }

    /** Their loops wait for JPEGs; hung up when no more come. */
    private void closeJpegViewers() {
        for (com.miroir.core.Format f : formats) if (f.carries().contains("jpeg")) f.closeAll();
    }

    private int formatViewers() {
        int n = 0;
        // Listeners of the sound alone don't need the picture
        for (com.miroir.core.Format f : formats) if (!(f instanceof com.miroir.core.RawSound)) n += f.viewers();
        return n;
    }

    private void onH264ViewersChanged(boolean needKeyframe) {
        com.miroir.core.VideoCodec.Encoder s = h264;
        if (needKeyframe && s != null) s.requestKeyframe();
        wakeCapture();
        updateNotification();
    }

    /** Asks the capture thread to look again at whether anything needs the screen. */
    private void wakeCapture() {
        Handler h = imageHandler;
        if (h != null) h.post(this::syncCapture);
    }

    /** Whether anything needs the screen's pictures right now. */
    private boolean screenWanted() {
        if (!running || paused.get()) return false;
        // Motion detection watches the picture as it would be streamed, viewers or not
        return viewerCount() > 0 || snapshotWaiters.get() > 0 || motionActive()
            || android.os.SystemClock.uptimeMillis() < pictureWantedUntil;
    }

    /**
     * Someone is about to watch but isn't counted yet: a viewer or an RTSP client waiting for
     * the stream's first frame. Keeps the capture awake for a few seconds.
     */
    private volatile long pictureWantedUntil;

    private volatile boolean screenDetached;

    /**
     * Runs on imageHandler. With nobody watching, or paused, the screen isn't drawn for Miroir at
     * all and the H.264 encoder rests: no copy of each frame, no encoding, far less battery.
     * Attached again as soon as a viewer, a snapshot or motion detection needs it. Also run every
     * few seconds, as a rebuild or a request for a fresh frame attaches the display by itself.
     */
    private void syncCapture() {
        VirtualDisplay vd = virtualDisplay;
        if (vd == null || rebuilding.get()) return;
        boolean want = screenWanted();
        // Motion detection alone looks at a small sample a few times a second: the encoder rests
        // and the compositor draws no faster than that, for nobody
        boolean motionOnly = want && viewerCount() == 0 && snapshotWaiters.get() == 0
            && android.os.SystemClock.uptimeMillis() >= pictureWantedUntil;
        com.miroir.core.VideoCodec.Encoder s = h264;
        Compositor comp = compositor;
        if (comp != null) {
            comp.setFrameMs(motionOnly ? Math.max(frameMs(), Compositor.SAMPLE_EVERY_MS) : frameMs());
            comp.setResting(!want || motionOnly);
        }
        try {
            if (motionOnly) {
                if (s != null) s.setSuspended(true);
                if (screenDetached) {
                    screenDetached = false;
                    vd.setSurface(displaySurface());
                }
            } else if (!want) {
                if (s != null) s.setSuspended(true);
                vd.setSurface(null);
                if (!screenDetached) {
                    screenDetached = true;
                    ErrorReporter.get().info(ErrorReporter.Source.SCREEN_CAPTURE, "Nobody watching: capture resting");
                }
            } else if (screenDetached || (s != null && s.suspended())) {
                screenDetached = false;
                vd.setSurface(displaySurface());
                if (s != null) s.setSuspended(false);
                // What the compositor drew while the encoder rested never reached it: the first
                // picture after a rest is drawn again, so a snapshot or new viewer starts from now
                Compositor c = compositor;
                if (c != null) {
                    if (s != null) s.requestKeyframe();
                    c.redrawSoon(200);
                }
                ErrorReporter.get().info(ErrorReporter.Source.SCREEN_CAPTURE, "Capture back on");
            }
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.VIRTUAL_DISPLAY, "Couldn't rest the capture: " + e.getMessage());
        }
    }

    private void setBitrate() {
        com.miroir.core.VideoCodec.Encoder h = h264;
        if (h != null) h.setBitrate(h264Bitrate(capWidth, capHeight, fps(), quality()));
    }

    /**
     * Runs on the ticker. Sees how the viewers and the encoder kept up since the last look, and
     * when the quality adjusts by itself, lets it follow. Always measures, so turning it on
     * later starts from a fresh window.
     */
    private void lookAtViewers() {
        int stuck = DeadlineStream.sweep(android.os.SystemClock.uptimeMillis());
        perfHungUp.addAndGet(stuck);
        if (stuck > 0) ErrorReporter.get().info(ErrorReporter.Source.NETWORK,
            "Hung up on " + stuck + " viewer" + (stuck > 1 ? "s" : "") + " that stopped taking data");
        if (!running) return;
        wakeCapture();
        keepH264Going();
        // A viewer that shrank a while ago, or went quiet
        refit();
        long nowNs = System.nanoTime(), spent = encodeNanos.get();
        float load = 0;
        float delivered;
        // In MJPEG, a frame made with nobody behind is delivered
        delivered = !sessionH264 && framesEncoded.get() > framesSeen ? 1 : -1;
        for (com.miroir.core.Format f : formats) {
            if (!f.reportsPace()) continue;
            float d = f.worstDelivered();
            if (d >= 0) delivered = delivered < 0 ? d : Math.min(delivered, d);
        }
        // RTSP viewers, by the rtp module that cuts their tracks
        com.miroir.core.Rtp rtp = com.miroir.core.Modules.first(com.miroir.core.Rtp.class);
        if (rtp != null && rtp.reportsPace()) {
            float d = rtp.worstDelivered();
            if (d >= 0) delivered = delivered < 0 ? d : Math.min(delivered, d);
        }
        if (!sessionH264) {
            if (lookedAt != 0) load = (spent - encodeNanosSeen) / (float) Math.max(1, nowNs - lookedAt);
        }
        framesSeen = framesEncoded.get();
        encodeNanosSeen = spent;
        lastLoad = load;
        lookedAt = nowNs;
        if (!autoQuality.get() || paused.get() || viewerCount() == 0) return;
        int changed;
        synchronized (auto) {
            changed = auto.step(delivered, load);
            liveQuality.set(auto.quality());
            livePercent.set(auto.percent());
            liveFps.set(auto.fps());
        }
        if (changed == 0) return;
        ErrorReporter.get().info(ErrorReporter.Source.IMAGE_ENCODE, "Auto quality " + liveQuality.get()
            + "%, size " + livePercent.get() + "%, " + liveFps.get() + " fps (slowest viewer got "
            + Math.round(delivered * 100) + "%, encoder busy " + Math.round(load * 100) + "%)");
        if ((changed & AutoQuality.SIZE) != 0) rebuildAtScreenSize();
        if ((changed & AutoQuality.FPS) != 0) {
            Compositor c = compositor;
            if (c != null) c.setFrameMs(frameMs());
            com.miroir.core.Camera.Feed cam = camera;
            if (cam != null) cam.setFps(cameraFps());
        }
        if (sessionH264 && (changed & AutoQuality.QUALITY) != 0) setBitrate();
        sendBroadcast(new Intent(ACTION_VIEWERS_CHANGED).setPackage(getPackageName()));
    }

    /** Same path as the phone turning: a new capture at the new size. */
    private void rebuildAtScreenSize() {
        ExecutorService rebuilds = rebuildExecutor;
        if (rebuilds != null && !rebuilds.isShutdown()) rebuilds.execute(() -> {
            Display d = displayManager != null ? displayManager.getDisplay(Display.DEFAULT_DISPLAY) : null;
            if (d == null || !running) return;
            DisplayMetrics m = new DisplayMetrics();
            d.getRealMetrics(m);
            safeRebuild(m.widthPixels, m.heightPixels, false);
        });
    }

    /** Starts the H.264 encoder at the capture size. Frames are held back while paused. */
    private void startH264(int w, int h) throws Exception {
        int fps = fps();
        com.miroir.core.VideoCodec codec = h264Codec();
        if (codec == null) throw new UnsupportedOperationException("no H.264 in this build");
        String id = codec.id();
        com.miroir.core.VideoCodec.Encoder s = codec.create(w, h, fps, codec.bitrateFor(w, h, fps, quality()), h264Profile.get(),
            new com.miroir.core.VideoCodec.Sink() {
                @Override public void onEncoded(int bytes, boolean key) {
                    perfCodecFrames.incrementAndGet();
                    if (paused.get()) return;
                    framesEncoded.incrementAndGet();
                    frameBytes.addAndGet(bytes);
                }
                // Only to what takes this codec: an H.264-only format never gets H.265
                @Override public void onConfig(com.miroir.core.CodecConfig config) {
                    for (com.miroir.core.VideoListener l : videoListeners) if (l.takes(id)) l.videoConfig(config, w, h);
                }
                @Override public void onFrame(byte[] frame, int length, long ptsUs, boolean key) {
                    for (com.miroir.core.VideoListener l : videoListeners) if (l.takes(id)) l.videoFrame(frame, length, ptsUs, key);
                }
                @Override public void onResumed() {
                    for (com.miroir.core.VideoListener l : videoListeners) l.videoResumed();
                }
                @Override public void onRaw(byte[] record, boolean key) {
                    if (paused.get()) return;
                    rtspVideo.publish(record, key);
                }
                // Copies of every frame for nobody otherwise
                @Override public boolean wantsRaw() { return rtspVideo.size() > 0; }
            });
        s.start();
        h264 = s;
    }

    /** Some encoders reject odd sizes or are busy: MJPEG still works everywhere. */
    private void startH264OrMjpeg(int w, int h) {
        try {
            startH264(w, h);
        } catch (Exception e) {
            ErrorReporter.get().error(ErrorReporter.Source.IMAGE_ENCODE,
                "H.264 encoder unavailable (" + e.getMessage() + "), streaming MJPEG instead", e);
            sessionH264 = false;
        }
    }

    private void stopH264() { stopH264(false); }

    /**
     * {@code handOver}: a new encoder follows at once (a turn, a new size), and the H.264 viewers
     * stay for its keyframe; otherwise they're hung up.
     */
    private void stopH264(boolean handOver) {
        com.miroir.core.VideoCodec.Encoder s = h264;
        h264 = null;
        if (s != null) s.stop();
        // TVs load the stream again either way
        tvStreamsCut = android.os.SystemClock.uptimeMillis();
        if (!handOver) {
            cutVideoViewers();
            return;
        }
        for (com.miroir.core.VideoListener l : videoListeners) l.videoReplaced();
        // RTSP and WHIP go on from the new keyframe, its SPS and PPS in front
        rtspVideo.restartFromKeyframe();
        for (com.miroir.core.Format f : formats) {
            if (f instanceof com.miroir.core.VideoListener || f instanceof com.miroir.core.RawSound) continue;
            if (f.carries().contains("h264") || f.carries().contains("jpeg")) f.closeAll();
        }
    }

    /** Viewers reconnect and get the init segment for the new size; the sound alone goes on. */
    private void cutVideoViewers() {
        for (com.miroir.core.Format f : formats) if (!(f instanceof com.miroir.core.RawSound)) f.closeAll();
        rtspVideo.closeAll();
    }

    /** Runs on imageHandler. Re-attaching the surface makes the system render a fresh frame. */
    private void requestH264Frame() {
        // A suspended encoder makes nothing, keyframe or not: wake it first
        pictureWantedUntil = android.os.SystemClock.uptimeMillis() + 5000;
        syncCapture();
        VirtualDisplay vd = virtualDisplay;
        com.miroir.core.VideoCodec.Encoder s = h264;
        if (vd == null || s == null || rebuilding.get()) return;
        try {
            vd.setSurface(null);
            vd.setSurface(displaySurface());
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.VIRTUAL_DISPLAY,
                "Couldn't request a first H.264 frame: " + e.getMessage());
        }
    }

    /**
     * Some encoders (MediaTek) ignore "repeat the last frame" and send nothing while the screen
     * is still: Kodi and other players give up after some seconds without data. With an H.264
     * viewer and no frame for a while, the display draws again.
     */
    private void keepH264Going() {
        com.miroir.core.VideoCodec.Encoder s = h264;
        if (s == null || s.suspended() || rebuilding.get()) return;
        // Pushes count too: a push of a still screen would otherwise never get its first frame
        if (viewerCount() == 0) return;
        if (android.os.SystemClock.uptimeMillis() - s.lastFrameAt() < 2000) return;
        Handler h = imageHandler;
        if (h != null) h.post(this::requestH264Frame);
    }

    /** Where the virtual display draws: the compositor while a camera is on, else the stream itself. */
    private android.view.Surface displaySurface() {
        // Sound only: the display stays, for the sound to come back to a picture, but draws nowhere
        if (soundOnly) return null;
        Compositor c = compositor;
        return c != null ? c.screenInput() : captureSurface();
    }

    private boolean mayRecordAudio() {
        return androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO)
            == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private boolean mayUseCamera() {
        return androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA)
            == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** The service types it runs as: the screen, and the camera while one is on. */
    private void goForeground(int port) {
        android.app.Notification n = buildNotification(port);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && noScreen()) {
            // The microphone too, when the sound comes from it
            int types = (cameraOnly ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA : 0)
                | (audioEnabled.get() && usesMic() && mayRecordAudio() ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0);
            startForeground(NOTIFICATION_ID, n, types != 0 ? types : android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            int types = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            if (cameraMode != 0 && mayUseCamera()) types |= android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
            // Recording the phone's sound counts as the microphone: without this type Android
            // stops it a minute or so after another app comes to the front
            int mic = audioEnabled.get() && mayRecordAudio() ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0;
            try {
                startForeground(NOTIFICATION_ID, n, types | mic);
            } catch (RuntimeException e) {
                // Android 14 refuses the microphone to a service asking from the background
                if (mic == 0) throw e;
                ErrorReporter.get().warn(ErrorReporter.Source.AUDIO_CAPTURE,
                    "The sound may stop while another app is in front: " + e.getMessage());
                startForeground(NOTIFICATION_ID, n, types);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    /** Motion detection runs: it was asked for, and ONVIF is there to tell NVRs. */
    private static boolean motionActive() { return motionEnabled.get() && onvifEnabled.get(); }

    /**
     * Puts the compositor between the screen and the stream while something needs it (a camera,
     * the date stamp, motion detection, a crop), opens or closes the camera, and takes it away when
     * nothing needs it any more.
     */
    private void syncCompositor() {
        // Light has no camera, motion or date stamp: the screen goes straight into the stream
        if (Light.ON || !running) return;
        boolean cameraWanted = cameraMode != 0;
        if (cameraWanted && !mayUseCamera() && camera == null && !warnedNoCamera) {
            warnedNoCamera = true;
            ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, "No camera permission, streaming the screen alone");
        }
        if (!cameraWanted) warnedNoCamera = false;
        boolean camera = cameraWanted && mayUseCamera();
        boolean motionWanted = motionActive();
        // Paused for privacy: nothing is watched either
        boolean motion = motionWanted && !paused.get();
        // Sound only, there's no picture to draw anything into
        if (soundOnly || (!camera && videoMods.fromSource().isEmpty() && !motionWanted && crop.none())) {
            if (compositor != null) stopCamera();
            onvifMotion(false);
            return;
        }
        if (compositor == null && !startCompositor()) return;
        Compositor c = compositor;
        if (c == null) return;
        c.setMode(cameraMode);
        c.setMods(videoMods);
        c.modsChanged();
        motionDetector.setSensitivity(motionSensitivity);
        motionDetector.setHoldMs(motionHoldS * 1000L);
        c.setMotion(motion ? motionDetector : null, motionListener);
        if (!motion) onvifMotion(false);
        // Paused, the camera closes (its light goes off) but its place in the picture stays
        boolean open = camera && !paused.get();
        if (open && this.camera == null && !cameraOpening) {
            goForeground(savedPort);
            openCamera();
        } else if (!open && (this.camera != null || cameraOpening)) {
            closeCamera();
        }
    }

    private boolean warnedNoCamera;

    /** Puts the compositor between the screen and the stream, drawing the screen alone for now. */
    private boolean startCompositor() {
        android.view.Surface output = captureSurface();
        if (output == null) return false;
        VirtualDisplay vd = virtualDisplay;
        try {
            // A surface takes pictures from one source at a time: the display lets go first
            if (vd != null) vd.setSurface(null);
            Compositor c = new Compositor(output, capWidth, capHeight, screenW, screenH, fps());
            c.setFrameMs(frameMs());
            c.setMode(cameraMode);
            c.setScreenOff(screenOff);
            compositor = c;
            if (vd != null) vd.setSurface(c.screenInput());
            return true;
        } catch (Exception e) {
            ErrorReporter.get().error(ErrorReporter.Source.CAMERA, "Couldn't mix the picture: " + e.getMessage(), e);
            stopCamera();
            return false;
        }
    }

    /** The camera off, the compositor kept for the stamp or motion detection. */
    private void closeCamera() {
        cameraGeneration.incrementAndGet();
        boolean waiting = cameraOpening;
        cameraOpening = false;
        closeSecond();
        com.miroir.core.Camera.Feed f = camera;
        camera = null;
        applyCameraControls();
        if (f != null) {
            cameraClosedAt = android.os.SystemClock.uptimeMillis();
            f.close();
        }
        if (f != null || waiting) ErrorReporter.get().info(ErrorReporter.Source.CAMERA, "Camera off");
        Compositor c = compositor;
        if (c != null) c.cameraGone();
        if (running) goForeground(savedPort);
        if (f != null || waiting) cameraChanged();
    }

    /** The cameras open now get the light, focus and zoom asked for; the viewer pages see it. */
    private void applyCameraControls() {
        com.miroir.core.CameraControl c = cameraControl();
        if (c != null) c.setFeeds(camera, camera2); else pushCameraState();
    }

    /** A viewer's Swap: the second camera becomes the main one, kept in the settings as the app would. */
    private void swapCameras() {
        if (camera2 == null) return;
        String main = cameraLens;
        cameraLens = cameraLens2;
        cameraLens2 = main;
        cameraFront = !cameraFront;
        new Settings(this).putBoolean(CameraSource.KEY_FRONT, cameraFront);
        sendBroadcast(new Intent(ACTION_CAMERA_SWAPPED).setPackage(getPackageName()));
        ErrorReporter.get().info(ErrorReporter.Source.CAMERA, "Cameras swapped by a viewer");
        openCamera();
    }

    /** A viewer in control asked, on the main thread. The keys are checked by {@link RemoteControl}. */
    private void cameraFromViewer(JSONObject m) {
        if (!running) return;
        com.miroir.core.CameraControl.fromViewer(cameraControlFor("browsers"), m);
        if (m.has("pause")) pauseAsked(m.optBoolean("pause"), "by a viewer");
        if (m.optBoolean("restart")) restartAsked("by a viewer");
        if (m.optBoolean("swap")) swapCameras();
        // A light that isn't there leaves things as they were: the page goes back to the truth
        pushCameraState();
    }

    // What the camera is doing, for the camera menu on viewer pages
    private volatile boolean cameraLight;
    private volatile float[] cameraZoomRange = {1, 1};
    private volatile String lastCameraJson;

    private String cameraJson() {
        return com.miroir.core.CameraControl.json(cameraMode != 0 && camera != null, camera2 != null,
            onvifDevice.torch(), cameraLight, onvifDevice.autoFocus(), onvifDevice.zoom(), cameraZoomRange);
    }

    /** Only when something changed: a zoom move calls this twenty times a second. */
    private void pushCameraState() {
        refreshLight();
        String json = cameraJson();
        if (json.equals(lastCameraJson)) return;
        lastCameraJson = json;
        pushSseEvent(json);
    }

    private static volatile boolean lightOffered, lightOn;

    /** The phone's own Light button and notification action follow the camera and its light. */
    private void refreshLight() {
        com.miroir.core.CameraControl c = cameraControl();
        boolean offered = running && camera != null && cameraLight && c != null;
        boolean on = offered && c.torch();
        if (offered == lightOffered && on == lightOn) return;
        lightOffered = offered;
        lightOn = on;
        mainHandler.post(() -> {
            updateNotification();
            sendBroadcast(new Intent(ACTION_LIGHT_CHANGED).setPackage(getPackageName()));
        });
    }

    /** The phone itself may always switch the light: no viewer's control is needed. */
    private void toggleLight() {
        com.miroir.core.CameraControl c = cameraControl();
        if (c == null || camera == null || !cameraLight) return;
        boolean on = !c.torch();
        if (c.setTorch(on)) ErrorReporter.get().info(ErrorReporter.Source.CAMERA, on ? "Light on" : "Light off");
        pushCameraState();
    }

    /** The camera came or went: a viewer may control it, or not any more. */
    private void cameraChanged() {
        control.backendChanged();
        pushCameraState();
    }

    private void pauseAsked(boolean on, String by) {
        if (!running || paused.get() == on) return;
        ErrorReporter.get().info(ErrorReporter.Source.NETWORK, (on ? "Pause asked " : "Resume asked ") + by);
        setPaused(on);
    }

    /** An NVR's "reboot": the stream starts again at the same size, and viewers come back by themselves. */
    private void restartAsked(String by) {
        ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Restart asked for " + by);
        ExecutorService rebuilds = rebuildExecutor;
        if (rebuilds == null || rebuilds.isShutdown()) return;
        rebuilds.execute(() -> {
            Display d = displayManager != null ? displayManager.getDisplay(Display.DEFAULT_DISPLAY) : null;
            if (d == null || !running) return;
            DisplayMetrics m = new DisplayMetrics();
            d.getRealMetrics(m);
            safeRebuild(m.widthPixels, m.heightPixels, true);
            if (rtsp != null) rtsp.closeClients();
        });
    }

    /** Opens the chosen lens, and the second one when asked, closing the ones before. */
    private void openCamera() {
        if (compositor == null) return;
        com.miroir.core.Camera.Feed old = camera;
        camera = null;
        if (old != null) { old.close(); cameraClosedAt = android.os.SystemClock.uptimeMillis(); }
        closeSecond();
        // A camera closes in the background: opened again at once, Android may still count it as taken
        int gen = cameraGeneration.incrementAndGet();
        long wait = cameraClosedAt + REOPEN_MS - android.os.SystemClock.uptimeMillis();
        if (wait > 0) {
            cameraOpening = true;
            mainHandler.postDelayed(() -> { if (gen == cameraGeneration.get() && running) openNow(); }, wait);
        } else openNow();
    }

    /** When a camera last closed, and the opens still to come: a newer one replaces an older one. */
    private volatile long cameraClosedAt = -REOPEN_MS;
    /** An open is waiting for the last close: the camera counts as on, and turning it off cancels the wait. */
    private volatile boolean cameraOpening;
    private final java.util.concurrent.atomic.AtomicInteger cameraGeneration = new java.util.concurrent.atomic.AtomicInteger();
    private static final long REOPEN_MS = 600;

    private void openNow() {
        cameraOpening = false;
        Compositor c = compositor;
        if (c == null || camera != null) return;
        com.miroir.core.Camera.Lens lens = com.miroir.core.Camera.find(lenses(this), cameraLens, cameraFront);
        if (lens == null) {
            ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, "This phone has no camera an app can use");
            return;
        }
        android.util.Size size = cameraModule().feed(this, lens, null, c.handler()).size(1280);
        com.miroir.core.Camera.Feed feed = cameraModule().feed(this, lens, c.cameraInput(size.getWidth(), size.getHeight()), c.handler());
        feed.setFps(cameraFps());
        feed.setOnFail(() -> mainHandler.post(() -> cameraFailed(feed)));
        cameraLight = feed.hasTorch();
        cameraZoomRange = feed.zoomRange();
        camera = feed;
        applyCameraControls();
        cameraW = size.getWidth();
        cameraH = size.getHeight();
        turnCamera();
        try {
            feed.open();
            ErrorReporter.get().info(ErrorReporter.Source.CAMERA, "Camera " + lens.key() + " at " + size);
        } catch (Exception e) {
            ErrorReporter.get().error(ErrorReporter.Source.CAMERA, "Couldn't open the camera: " + e.getMessage(), e);
        }
        openSecond(c, lens);
        cameraChanged();
    }

    private volatile com.miroir.core.Camera.Feed camera2;
    private int camera2W = 1280, camera2H = 720;

    /** The other side's lens too, when asked and this phone hasn't refused it already. */
    private void openSecond(Compositor c, com.miroir.core.Camera.Lens main) {
        if (cameraLens2.isEmpty() || secondFailed) return;
        com.miroir.core.Camera.Lens lens = com.miroir.core.Camera.find(lenses(this), cameraLens2, !main.front);
        // A phone with a camera on one side only has nothing to show as the second
        if (lens == null || lens.front == main.front) return;
        if (!cameraModule().together(this, main, lens)) ErrorReporter.get().info(ErrorReporter.Source.CAMERA,
            "This phone doesn't list " + main.cameraId + " and " + lens.cameraId + " as running together: trying anyway");
        android.util.Size size = cameraModule().feed(this, lens, null, c.handler()).size(1280);
        com.miroir.core.Camera.Feed feed = cameraModule().feed(this, lens, c.camera2Input(size.getWidth(), size.getHeight()), c.handler());
        feed.setFps(cameraFps());
        feed.setOnFail(() -> mainHandler.post(() -> cameraFailed(feed)));
        camera2 = feed;
        camera2W = size.getWidth();
        camera2H = size.getHeight();
        cameraLight = cameraLight || feed.hasTorch();
        applyCameraControls();
        turnCamera();
        try {
            feed.open();
            ErrorReporter.get().info(ErrorReporter.Source.CAMERA, "Second camera " + lens.key() + " at " + size);
        } catch (Exception e) {
            cameraFailed(feed);
        }
    }

    private void closeSecond() {
        com.miroir.core.Camera.Feed f = camera2;
        camera2 = null;
        if (f == null) return;
        applyCameraControls();
        f.close();
        cameraClosedAt = android.os.SystemClock.uptimeMillis();
        Compositor c = compositor;
        if (c != null) c.camera2Gone();
    }

    /**
     * A camera failed or was taken. With two running, it is most likely the phone refusing both at
     * once: the main camera opens again alone and the app says so.
     */
    private void cameraFailed(com.miroir.core.Camera.Feed feed) {
        if (feed != camera && feed != camera2) return;
        if (camera2 == null) return; // one camera alone: as before, the warning is enough
        secondFailed = true;
        ErrorReporter.get().warn(ErrorReporter.Source.CAMERA, getString(R.string.camera_second_failed));
        sendBroadcast(new Intent(ACTION_CAMERA_SWAPPED).setPackage(getPackageName()).putExtra(EXTRA_SECOND_FAILED, true));
        openCamera();
    }

    private int cameraW = 1280, cameraH = 720;

    /** Tells the compositor how the camera's picture stands, for how the phone is held now. */
    private int cameraTurnedTo = -1;

    private void turnCamera() {
        Compositor c = compositor;
        com.miroir.core.Camera.Feed f = camera;
        if (c == null || f == null) return;
        Display d = displayManager != null ? displayManager.getDisplay(Display.DEFAULT_DISPLAY) : null;
        int degrees = d == null ? 0 : d.getRotation() * 90;
        int turn = com.miroir.core.Camera.turn(degrees, -1);
        boolean sideways = f.sideways();
        c.setCamera(turn, sideways ? cameraH : cameraW, sideways ? cameraW : cameraH);
        com.miroir.core.Camera.Feed f2 = camera2;
        if (f2 != null) {
            boolean side2 = f2.sideways();
            c.setCamera2(turn, side2 ? camera2H : camera2W, side2 ? camera2W : camera2H);
        }
        if (turn != cameraTurnedTo) {
            cameraTurnedTo = turn;
            ErrorReporter.get().info(ErrorReporter.Source.CAMERA, "Camera turned to " + turn + "° with the phone at " + degrees + "°");
        }
    }

    /** Back to the screen going straight into the stream. */
    private void stopCamera() {
        // The light goes off with the camera, and isn't lit again by the next one
        com.miroir.core.CameraControl cc = cameraControl();
        if (cc != null && camera != null) cc.setTorch(false);
        cameraGeneration.incrementAndGet();
        boolean waiting = cameraOpening;
        cameraOpening = false;
        closeSecond();
        com.miroir.core.Camera.Feed f = camera;
        camera = null;
        applyCameraControls();
        if (f != null) {
            cameraClosedAt = android.os.SystemClock.uptimeMillis();
            f.close();
        }
        if (f != null || waiting) ErrorReporter.get().info(ErrorReporter.Source.CAMERA, "Camera off");
        Compositor c = compositor;
        compositor = null;
        VirtualDisplay vd = virtualDisplay;
        if (vd != null && running) {
            try { vd.setSurface(null); } catch (Exception ignored) {}
        }
        if (c != null) {
            c.clearOutput();
            c.release();
        }
        if (vd != null && running) {
            try { vd.setSurface(displaySurface()); } catch (Exception ignored) {}
        }
        if (running) goForeground(savedPort);
        if (f != null || waiting) cameraChanged();
    }

    /** The surface the stream itself takes its pictures from: the encoder's, or the JPEG reader's. */
    private android.view.Surface captureSurface() {
        com.miroir.core.VideoCodec.Encoder s = h264;
        if (s != null) return s.surface();
        ImageReader r = imageReader;
        return r != null ? r.getSurface() : null;
    }

    /** {@code newSettings} also takes a new codec or frame rate, so it rebuilds at the same size too. */
    private void safeRebuild(int newRawW, int newRawH, boolean newSettings) {
        boolean wasH264 = sessionH264, handedOver = false;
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

            int[] size = capSizes(newRawW, newRawH);
            int newW = size[0], newH = size[1], newScreenW = size[2], newScreenH = size[3];
            if (newW <= 0 || newH <= 0) {
                ErrorReporter.get().warn(ErrorReporter.Source.DISPLAY_CHANGE,
                    "Invalid computed size " + newW + "x" + newH + ", skipping rebuild");
                return;
            }
            if (!newSettings && newW == capWidth && newH == capHeight && newScreenW == screenW && newScreenH == screenH) {
                // Turned from one side to the other: the stream keeps its size, the camera turns all the same
                turnCamera();
                pushSize();
                return;
            }

            if (!newSettings) TimeUnit.MILLISECONDS.sleep(150);
            if (!running) return;

            if (virtualDisplay != null) {
                try { virtualDisplay.setSurface(null); }
                catch (Exception ignored) {}
            }
            Compositor mixing = compositor;
            if (mixing != null) mixing.clearOutput();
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
            if (sessionH264) {
                // The H.264 viewers wait for the new encoder: the stream goes on in its new shape
                stopH264(true);
                handedOver = true;
            }
            if (newSettings) sessionH264 = h264Session();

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
            screenW   = newScreenW;
            screenH   = newScreenH;
            pictureChanged();
            streamWidth.set(capWidth);
            streamHeight.set(capHeight);

            final int lW   = capWidth;
            final int lH   = capHeight;
            final int lDpi = capDpi;

            if (sessionH264) startH264OrMjpeg(lW, lH);
            if (!sessionH264) imageReader = createImageReader(lW, lH);
            if (sessionH264 && !wasH264) {
                // Their loops wait for JPEGs that no longer come
                closeJpegViewers();
                synchronized (frameLock) { frameLock.notifyAll(); }
            }
            latestFrame.set(null); // old size/orientation
            if (paused.get() && imageHandler != null) imageHandler.post(this::publishPauseCard);

            if (virtualDisplay != null) {
                try {
                    virtualDisplay.resize(newScreenW, newScreenH, lDpi);
                    Compositor c = compositor;
                    if (c != null) {
                        c.setOutput(captureSurface(), lW, lH, newScreenW, newScreenH);
                        turnCamera();
                    }
                    virtualDisplay.setSurface(displaySurface());
                    if (sessionH264 != wasH264) pushSseEvent(sessionJson(sessionId.get()));
                    else pushSize();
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
            } else if (cameraOnly) {
                // Nothing of the screen to resize: only the compositor draws, into the new size
                Compositor c = compositor;
                if (c != null) {
                    c.setOutput(captureSurface(), lW, lH, newScreenW, newScreenH);
                    turnCamera();
                }
                if (sessionH264 != wasH264) pushSseEvent(sessionJson(sessionId.get()));
                else pushSize();
                ErrorReporter.get().info(ErrorReporter.Source.DISPLAY_CHANGE, "Rebuild done: " + lW + "x" + lH);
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
            // No new encoder after all (MJPEG now, or it failed): its viewers reconnect
            if (handedOver && h264 == null) cutVideoViewers();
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

        int[] size = capSizes(rawW, rawH);
        capWidth  = size[0];
        capHeight = size[1];
        screenW   = size[2];
        screenH   = size[3];
        pictureChanged();
        if (capWidth <= 0 || capHeight <= 0) {
            throw new IllegalStateException("Computed invalid cap size: " + capWidth + "x" + capHeight);
        }

        streamWidth.set(capWidth);
        streamHeight.set(capHeight);
        if (sessionH264) startH264OrMjpeg(capWidth, capHeight);
        if (!sessionH264) imageReader = createImageReader(capWidth, capHeight);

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

    static final int MIN_SIZE = 144, MAX_SIZE = 3840;

    /** {@code percent} of the screen's own size, even, within what encoders take. Follows rotation and folding. */
    static int[] scaled(int rawW, int rawH, int percent) {
        return new int[]{
            Math.max(MIN_SIZE, Math.min(MAX_SIZE, Math.round(rawW * percent / 100f))) & ~1,
            Math.max(MIN_SIZE, Math.min(MAX_SIZE, Math.round(rawH * percent / 100f))) & ~1};
    }

    /**
     * The stream's size, then the size the whole screen is drawn at. A crop's part is sized as the
     * whole screen would be, and the screen around it drawn at the same scale, never above its own.
     * Turned a quarter, the stream is sized as the part would be the other way round.
     */
    static int[] capSizes(int rawW, int rawH) { return capSizes(rawW, rawH, crop, turned); }

    static int[] capSizes(int rawW, int rawH, Crop c) { return capSizes(rawW, rawH, c, false); }

    static int[] capSizes(int rawW, int rawH, Crop c, boolean turned) {
        int cw = c.width(rawW), ch = c.height(rawH);
        int[] out = turned ? computeCapSize(ch, cw) : computeCapSize(cw, ch);
        // The stream as the screen is turned
        int ow = turned ? out[1] : out[0], oh = turned ? out[0] : out[1];
        if (c.none()) return new int[]{out[0], out[1], ow, oh};
        float scale = Math.min(1f, Math.min(ow / (float) cw, oh / (float) ch));
        return new int[]{out[0], out[1],
            Math.max(2, Math.round(rawW * scale)) & ~1, Math.max(2, Math.round(rawH * scale)) & ~1};
    }

    /** Remote control lands where the viewer touched, wherever that part of the screen is now. */
    private void pictureChanged() {
        RemoteControl remote = remoteControl();
        if (remote != null) remote.setPicture(crop.picture(turned ? capHeight : capWidth, turned ? capWidth : capHeight, screenW, screenH));
    }

    /** The paths that serve the picture, which sound only has none of. */
    static boolean isPicturePath(String path) {
        return "/stream".equals(path) || "/video.mp4".equals(path) || "/video.h264".equals(path) || "/live.mp4".equals(path) || "/snapshot.jpg".equals(path)
            || "/live.m3u8".equals(path);
    }

    static boolean isSoundOnly() { return soundOnly && streamActive; }

    /** Android lets an app record the sound other apps play from 10 on. */
    /** Some sound can be recorded: the phone's (Android 10+), or the microphone's where the build has it. */
    static boolean canRecordSound() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || hasMic(); }

    static boolean hasMic() { return soundSource(true) != null; }

    /** The microphone, or what the phone plays; null when the build has no such sound. */
    static com.miroir.core.SoundSource soundSource(boolean microphone) {
        for (com.miroir.core.SoundSource s : com.miroir.core.Modules.of(com.miroir.core.SoundSource.class)) if (s.microphone() == microphone) return s;
        return null;
    }

    /** What the phone plays can be recorded: Android 10+, with the screen capture. */
    static boolean canRecordApps() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && soundSource(false) != null; }

    /** The source asked for, as this phone and build can give it. */
    static String soundSourceNow() { return soundSourceFor(soundSource); }

    static String soundSourceFor(String asked) {
        if (!hasMic()) return SoundEnds.PHONE;
        if (!canRecordApps()) return SoundEnds.MIC;
        return SoundEnds.MIC.equals(asked) ? SoundEnds.MIC : SoundEnds.PHONE;
    }

    /** A microphone step is on in the chain. */
    static boolean takesMic(com.miroir.core.Composer<com.miroir.core.AudioStep> chain) {
        for (com.miroir.core.Composer.Entry<com.miroir.core.AudioStep> e : chain.chain()) if (e.on && e.step.takesMic()) return true;
        return false;
    }

    /**
     * What is recorded for the sound: the base, from the source, and the microphone beside it for
     * the chain's microphone steps. Without the screen capture the phone's sound can't be had: its
     * microphone steps still get the microphone, over silence. Null when nothing can be recorded.
     */
    static final class Capture {
        /** {@link SoundEnds#PHONE} or {@link SoundEnds#MIC} */
        final String base;
        /** The microphone recorded beside the phone's sound, for the microphone steps */
        final boolean micBeside;
        /** The base is the microphone standing in for the phone's sound: it reaches only the steps */
        final boolean silentBase;

        Capture(String base, boolean micBeside, boolean silentBase) {
            this.base = base;
            this.micBeside = micBeside;
            this.silentBase = silentBase;
        }
    }

    static Capture captureFor(String source, boolean micSteps, boolean projection, boolean hasMic) {
        if (SoundEnds.MIC.equals(source)) return hasMic ? new Capture(SoundEnds.MIC, false, false) : null;
        if (projection) return new Capture(SoundEnds.PHONE, micSteps && hasMic, false);
        return micSteps && hasMic ? new Capture(SoundEnds.MIC, false, true) : null;
    }

    private static boolean usesMic() { return hasMic() && (SoundEnds.MIC.equals(soundSourceNow()) || takesMic(audioMods)); }

    /** "none", "horizontal" or "vertical" for what was given, or null if it's none of them. */
    static String parseFlip(String s) {
        if (s == null) return null;
        String v = s.trim().toLowerCase(Locale.ROOT);
        return FLIP_NONE.equals(v) || FLIP_H.equals(v) || FLIP_V.equals(v) ? v : null;
    }

    static int[] computeCapSize(int rawW, int rawH) {
        if (!sizePx) return scaled(rawW, rawH, percentNow());
        // Android fits the screen into any size itself, centered between black bars
        if (exactSize) return new int[]{maxWidth.get() & ~1, maxHeight.get() & ~1};
        return computeCapSize(rawW, rawH, maxWidth.get(), maxHeight.get());
    }

    private ImageReader createImageReader(int w, int h) {
        ImageReader reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(r -> onImageAvailable(r, w, h), imageHandler);
        return reader;
    }

    private void setPaused(boolean on) {
        if (paused.getAndSet(on) == on) return;
        control.setPaused(on);
        Handler h = imageHandler;
        if (h != null) {
            h.post(() -> {
                dropPendingImage();
                if (on) {
                    publishPauseCard();
                } else {
                    // The card must not linger: wait for a real frame, asking for one if the screen is static
                    latestFrame.set(null);
                    encodePendingOrRequestFrame();
                }
            });
        }
        com.miroir.core.VideoCodec.Encoder s = h264;
        if (!on && s != null) {
            // Frames were held back, so the next ones would reference ones viewers never got
            for (com.miroir.core.Format f : formats) f.restart();
            s.requestKeyframe();
        }
        wakeCapture();
        synchronized (audioLock) { audioLock.notifyAll(); }
        pushSseEvent("{\"type\":\"pause\",\"on\":" + on + "}");
        updateNotification();
        sendBroadcast(new Intent(ACTION_PAUSE_CHANGED).setPackage(getPackageName()));
        ErrorReporter.get().info(ErrorReporter.Source.SCREEN_CAPTURE, on ? "Stream paused" : "Stream resumed");
        // Motion stops while paused, and so does the camera
        ExecutorService rebuilds = rebuildExecutor;
        if (rebuilds != null && !rebuilds.isShutdown()) rebuilds.execute(this::syncCompositor);
    }

    /** Runs on imageHandler. Publishes the card MJPEG viewers see while paused, at the capture size. */
    private void publishPauseCard() { publishCard(R.string.paused_title, R.string.paused_subtitle, true); }

    /** Runs on imageHandler. A card MJPEG viewers see instead of the screen, at the capture size. */
    private void publishCard(int title, int subtitle, boolean pauseSign) {
        if (capWidth <= 0 || capHeight <= 0) return;
        try {
            byte[] jpeg = renderCard(capWidth, capHeight, getString(title), getString(subtitle), pauseSign);
            if (jpeg != null) publishFrame(jpeg);
        } catch (OutOfMemoryError | RuntimeException e) {
            ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE, "Couldn't draw a card: " + e.getMessage());
        }
    }

    /** Smaller text for a narrow picture, such as a phone held upright. */
    private static void fitWidth(android.graphics.Paint p, String text, float room) {
        float wide = p.measureText(text);
        if (wide > room) p.setTextSize(p.getTextSize() * room / wide);
    }

    static byte[] renderCard(int w, int h, String title, String subtitle, boolean pauseSign) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(bmp);
        c.drawColor(0xff0b0d12);
        float unit = Math.min(w, h) / 100f;
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        // Two rounded bars: the universal pause sign
        p.setColor(0xffe8eaf0);
        float cx = w / 2f, cy = h / 2f - 6 * unit, barW = 3.2f * unit, barH = 12 * unit, gap = 2.6f * unit;
        if (pauseSign) {
            c.drawRoundRect(cx - gap - barW, cy - barH / 2, cx - gap, cy + barH / 2, barW / 2, barW / 2, p);
            c.drawRoundRect(cx + gap, cy - barH / 2, cx + gap + barW, cy + barH / 2, barW / 2, barW / 2, p);
        }
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD));
        p.setTextSize(6 * unit);
        fitWidth(p, title, w * .9f);
        c.drawText(title, cx, cy + barH / 2 + 10 * unit, p);
        p.setTypeface(android.graphics.Typeface.DEFAULT);
        p.setColor(0xff8a90a2);
        p.setTextSize(3.4f * unit);
        fitWidth(p, subtitle, w * .9f);
        c.drawText(subtitle, cx, cy + barH / 2 + 16 * unit, p);
        ByteArrayOutputStream out = new ByteArrayOutputStream(32 * 1024);
        boolean ok = bmp.compress(Bitmap.CompressFormat.JPEG, 85, out);
        bmp.recycle();
        return ok ? out.toByteArray() : null;
    }

    /** Runs on imageHandler. Keeps only the newest image and hands off to the encoder. */
    private void onImageAvailable(ImageReader reader, int w, int h) {
        perfCaptured.incrementAndGet();
        if (!running || paused.get() || rebuilding.get() || blank()) {
            // Keep the reader drained, but nothing from the screen goes out while stopping, paused,
            // changing size, or with the screen off. The camera's compositor waits for a free slot to draw, and would
            // otherwise hang until the old reader closes: stopping with the camera on froze the app for 3 seconds
            dropPendingImage();
            try (Image ignored = reader.acquireLatestImage()) {
                // closed right away
            } catch (Exception ignored) {}
            return;
        }
        // Free the held image first: acquireLatestImage() needs the slot (maxImages=2)
        dropPendingImage();
        try {
            Image image = reader.acquireLatestImage();
            if (image == null) return;
            pendingImage = image;
            pendingW = w;
            pendingH = h;
            // No viewer yet: drop the cached JPEG so the next viewer doesn't start on a stale frame
            if (jpegViewers() == 0 && snapshotWaiters.get() == 0) latestFrame.set(null);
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
        if (pendingImage == null || (jpegViewers() == 0 && snapshotWaiters.get() == 0) || !running || paused.get()) return;
        long now  = android.os.SystemClock.uptimeMillis();
        long wait = lastEncodeMs + frameMs() - now;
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
        com.miroir.core.JpegFrames.Frame jpeg = imageToJpeg(image, pendingW, pendingH);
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
            vd.setSurface(displaySurface());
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

    private void publishFrame(byte[] jpeg) { publishFrame(com.miroir.core.JpegFrames.Frame.of(jpeg)); }

    private void publishFrame(com.miroir.core.JpegFrames.Frame jpeg) {
        framesEncoded.incrementAndGet();
        frameBytes.addAndGet(jpeg.length());
        synchronized (frameLock) {
            jpeg.seq = ++frameSeq;
            latestFrame.set(jpeg);
            frameLock.notifyAll();
        }
    }

    private void buildVirtualDisplay() {
        com.miroir.core.Screen.Capture sc = screen;
        if (sc == null) throw new IllegalStateException("No screen capture");
        android.view.Surface surface = displaySurface();
        if (surface == null && !soundOnly) throw new IllegalStateException("No capture surface");
        virtualDisplay = sc.mirror(screenW, screenH, capDpi, surface, imageHandler);
    }

    /** Runs on imageHandler. Always closes {@code image}. */
    private com.miroir.core.JpegFrames.Frame imageToJpeg(Image image, int imgWidth, int imgHeight) {
        long started = System.nanoTime();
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
                // About 10 MB each: freed now, not whenever the collector gets to it
                if (encodeBmp != null) encodeBmp.recycle();
                encodeBmp = Bitmap.createBitmap(bmpWidth, imgHeight, Bitmap.Config.ARGB_8888);
                // The screen is opaque: drawn into cropBmp it's a plain copy, not a blend
                encodeBmp.setHasAlpha(false);
                if (bmpWidth == imgWidth && cropBmp != null) {
                    cropBmp.recycle();
                    cropBmp = null;
                    cropCanvas = null;
                }
            }
            ByteBuffer srcBuf = planes[0].getBuffer();
            srcBuf.rewind();
            encodeBmp.copyPixelsFromBuffer(srcBuf);
            image.close();

            Bitmap out = encodeBmp;
            if (bmpWidth != imgWidth) {
                if (cropBmp == null || cropBmp.getWidth() != imgWidth || cropBmp.getHeight() != imgHeight) {
                    if (cropBmp != null) cropBmp.recycle();
                    cropBmp    = Bitmap.createBitmap(imgWidth, imgHeight, Bitmap.Config.ARGB_8888);
                    cropCanvas = new android.graphics.Canvas(cropBmp);
                }
                cropCanvas.drawBitmap(encodeBmp, 0, 0, null);
                out = cropBmp;
            }

            com.miroir.core.ImageCodec codec = jpegCodec();
            if (codec == null) return null;
            com.miroir.core.JpegFrames.Frame jpeg;
            synchronized (frameLock) { jpeg = jpegFrames.take(latestFrame.get()); }
            if (!codec.encode(out, quality(), jpeg)) {
                ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE, "The JPEG encoder returned false");
                return null;
            }
            return jpeg;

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
            encodeNanos.addAndGet(System.nanoTime() - started);
        }
    }
    private void stopCapture() {
        // Capture thread/handler refs upfront so concurrent stopCapture() calls
        // (from onStartCommand, MediaProjection.Callback, startCapture, onDestroy)
        // don't race on nulling the fields.
        final Handler localImageHandler = imageHandler;
        final HandlerThread localImageThread = imageThread;

        running = false;
        watchScreen(false);
        streamActive = false;
        shownViewers = 0;
        control.close();
        holdWireless(RemoteControl.Rights.NONE);
        paused.set(false);
        rebuildPending.set(false);

        try { displayManager.unregisterDisplayListener(displayListener); }
        catch (Exception ignored) {}

        stopAudioCapture();
        stopCasts();
        closeClients();
        // Before the display and the stream's surfaces go away underneath it
        stopCamera();
        // What NVRs and viewers set lasts as long as the stream
        com.miroir.core.CameraControl cc = cameraControl();
        if (cc != null) { cc.reset(); cc.setFeeds(null, null); }
        lightOffered = false;
        lightOn = false;
        onvifMotion(false);
        com.miroir.core.OnvifCamera o = onvif;
        if (o != null) o.clear();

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
        stopH264();
        sessionH264 = false;
        if (screen != null) {
            screen.stop();
            screen = null;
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

        watchNetworks(false);
        if (mdns != null) { mdns.stop(); mdns = null; }
        syncRtsp();
        syncOnvif();
        syncPush();

        // Closed so the next start reopens it with the current HTTP/HTTPS setting
        if (serverThread != null) { serverThread.interrupt(); serverThread = null; }
        if (serverSocket != null) {
            try { serverSocket.close(); } catch (IOException ignored) {}
            serverSocket = null;
        }

        releaseWakeLock();
        // The tile class can't even load before Android 7, so check here rather than inside it
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) MiroirTileService.requestUpdate(this);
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

    private void startAudioCapture() {
        if (!running) return;
        try {
            // Opus takes 16-bit at 48 kHz; the saved PCM settings are left as they are
            com.miroir.core.Module found = com.miroir.core.Modules.find(CODEC_OPUS);
            final com.miroir.core.AudioCodec opusCodec = found instanceof com.miroir.core.AudioCodec ? (com.miroir.core.AudioCodec) found : null;
            final boolean useOpus = opusCodec != null && CODEC_OPUS.equals(audioCodec.get());
            int sr    = useOpus ? opusCodec.sampleRate() : audioSampleRate.get();
            int ch    = audioChannels.get();
            int enc   = useOpus ? AudioFormat.ENCODING_PCM_16BIT : audioEncoding.get();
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
            // The phone's sound needs the screen capture; the microphone needs nothing
            final Capture capture = captureFor(soundSourceNow(), takesMic(audioMods), mediaProjection != null, hasMic());
            if (capture == null) {
                // The sound is what the phone plays, which only screen capture can record
                if (cameraOnly) ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE, "No sound with the camera alone");
                else if (soundSource(false) == null) ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE, "No sound in this build");
                else ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE,
                    "Cannot start audio: MediaProjection is null");
                return;
            }
            com.miroir.core.SoundSource apps = soundSource(false), mic = soundSource(true);
            com.miroir.core.SoundSource first = SoundEnds.MIC.equals(capture.base) ? mic : apps;
            com.miroir.core.SoundSource second = capture.micBeside ? mic : null;
            if (first == null) {
                ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE, "No sound in this build");
                return;
            }

            final int bitsPerSample = (enc == AudioFormat.ENCODING_PCM_8BIT) ? 8
                : (enc == AudioFormat.ENCODING_PCM_FLOAT) ? 32 : 16;

            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(enc)
                    .setSampleRate(sr)
                    .setChannelMask(chCfg)
                    .build();
            audioRecord = first.open(mediaProjection, format, minBuf * 16);
            if (audioRecord == null) {
                ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE, "The sound source can't record");
                return;
            }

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
            // For the microphone steps, recorded beside the phone's sound; without it, the phone's sound goes on alone
            AudioRecord micRec = null;
            if (second != null) {
                try {
                    micRec = second.open(mediaProjection, format, minBuf * 16);
                    if (micRec != null && micRec.getState() == AudioRecord.STATE_INITIALIZED) micRec.startRecording();
                    else if (micRec != null) { micRec.release(); micRec = null; }
                } catch (RuntimeException e) {
                    if (micRec != null) micRec.release();
                    micRec = null;
                }
                if (micRec == null) ErrorReporter.get().warn(ErrorReporter.Source.AUDIO_CAPTURE,
                    "The microphone can't record now, the phone's sound goes on alone");
            }
            micRecord = micRec;

            final int finalReadUnit  = minBuf;
            final int finalSr        = sr;
            final int finalCh        = ch;
            final int finalEnc       = enc;
            final AtomicInteger consecutiveErrors = new AtomicInteger(0);

            currentAudioBits = bitsPerSample;
            currentAudioRate = sr;
            currentAudioChannels = ch;

            com.miroir.core.AudioCodec.Encoder opusLocal = null;
            if (useOpus) {
                try {
                    opusLocal = opusCodec.open(ch, new com.miroir.core.AudioCodec.Outputs(rtspAudio, toFormats));
                } catch (Exception e) {
                    ErrorReporter.get().warn(ErrorReporter.Source.AUDIO_CAPTURE,
                        "No Opus encoder on this phone (" + e.getMessage() + "), serving PCM only");
                }
            }
            opus = opusLocal;
            final com.miroir.core.AudioCodec.Encoder finalOpus = opusLocal;
            // Without Opus, RTSP gets the recording as it is, from the PCM module
            com.miroir.core.AudioCodec.Encoder pcmLocal = null;
            com.miroir.core.Module pcmCodec = com.miroir.core.Modules.find(CODEC_PCM);
            if (opusLocal == null && pcmCodec instanceof com.miroir.core.AudioCodec) {
                pcmLocal = ((com.miroir.core.AudioCodec) pcmCodec).open(sr, ch, bitsPerSample, new com.miroir.core.AudioCodec.Outputs(rtspAudio, null));
            }
            pcm = pcmLocal;
            final com.miroir.core.AudioCodec.Encoder finalPcm = pcmLocal;

            // Own reference: other threads null the field on stop
            final AudioRecord rec = audioRecord;
            final AudioRecord mixIn = micRec;
            // The microphone is the recording itself: the microphone steps take it from there
            final boolean micBase = SoundEnds.MIC.equals(capture.base), silentBase = capture.silentBase;
            audioThread = new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
                byte[] buf = new byte[finalReadUnit];
                byte[] micBuf = mixIn != null ? new byte[finalReadUnit] : null;
                byte[] onlyMic = micBase ? new byte[finalReadUnit] : null;
                // The source's sound while the steps above the source run
                byte[] phone = new byte[finalReadUnit];
                // The picture's clock, so players can line the sound up with it
                AudioClock clock = new AudioClock(finalSr);
                while (running && !Thread.currentThread().isInterrupted()) {
                    if (!audioWanted()) {
                        // Nobody listening, or paused: stop recording until someone does
                        try {
                            rec.stop();
                            if (mixIn != null) mixIn.stop();
                            synchronized (audioLock) {
                                while (running && !audioWanted()) audioLock.wait(10_000);
                            }
                            if (!running) break;
                            rec.startRecording();
                            if (mixIn != null) mixIn.startRecording();
                        } catch (InterruptedException e) {
                            break;
                        } catch (IllegalStateException e) {
                            // Released while resting: the session is ending
                            break;
                        }
                        continue;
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
                    // The microphone goes to the chain's microphone steps, each where it sits
                    // One read of the chain per block, walked by index: no iterator each time
                    java.util.List<com.miroir.core.Composer.Entry<com.miroir.core.AudioStep>> chain = audioMods.chain();
                    int steps = chain.size();
                    boolean micSteps = false;
                    for (int i = 0; i < steps; i++) { com.miroir.core.Composer.Entry<com.miroir.core.AudioStep> m = chain.get(i); micSteps |= m.on && m.step.takesMic(); }
                    int micGot = 0;
                    if (mixIn != null && read > 0) {
                        // The same format at the same pace: as much as was just read; a short read is added in as far as it goes
                        int r;
                        while (micGot < read && (r = mixIn.read(micBuf, micGot, read - micGot)) > 0) micGot += r;
                    } else if (micBase && micSteps && read > 0) {
                        // The microphone is the base: each microphone step adds it again where it sits
                        System.arraycopy(buf, 0, onlyMic, 0, read);
                        micGot = read;
                        // Standing in for the phone's sound, which can't be had: only the steps bring it in
                        if (silentBase) SoundMix.silence(buf, read, finalEnc);
                    }
                    if (micSteps && micGot > 0) {
                        byte[] from = mixIn != null ? micBuf : onlyMic;
                        for (int i = 0; i < steps; i++) {
                            com.miroir.core.Composer.Entry<com.miroir.core.AudioStep> m = chain.get(i);
                            if (m.on && m.step.takesMic()) m.step.mic(from, micGot);
                        }
                    }
                    // The Sound page's meter: the source as recorded, before the chain
                    if (read > 0 && SoundLevel.wanted) SoundLevel.add(buf, read, finalEnc);
                    if (read > 0) com.miroir.core.SoundChain.run(chain, buf, read, phone, finalEnc, finalSr, finalCh);
                    long ptsUs = read > 0 ? clock.start(AudioClock.nowUs(), read / (bitsPerSample / 8 * finalCh)) : 0;
                    if (read > 0 && finalOpus != null && !paused.get() && opusTaken()) finalOpus.feed(buf, read, ptsUs);
                    com.miroir.core.AudioCodec.Encoder a = aac;
                    if (read > 0 && a != null && bitsPerSample == 16 && !paused.get()) a.feed(buf, read, ptsUs);
                    if (read > 0 && finalPcm != null && !paused.get()) finalPcm.feed(buf, read, ptsUs);
                    if (read > 0) perfAudioReads.incrementAndGet();
                    // Each listener writes on its own thread: a slow one can't hold up the recording
                    if (read > 0 && !paused.get()) {
                        byte[] copy = null;
                        for (com.miroir.core.RawSound r : rawSounds) {
                            if (r.viewers() == 0) continue;
                            if (copy == null) copy = java.util.Arrays.copyOf(buf, read);
                            r.samples(copy);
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

    private void stopAudioCapture() {
        Thread thread = audioThread;
        AudioRecord rec = audioRecord, micRec = micRecord;
        audioThread = null;
        audioRecord = null;
        micRecord = null;
        // The next recording can have another format, which players only learn when they connect.
        // Before waiting for the thread below, as it could be stuck sending to one of them.
        for (com.miroir.core.RawSound r : rawSounds) r.closeAll();
        // Their description named the old format
        rtspAudio.closeAll();
        if (thread != null) thread.interrupt();
        if (rec != null) {
            // Stopping ends a read in progress; released only once nothing reads from it
            try { rec.stop(); } catch (Exception ignored) {}
            if (micRec != null) try { micRec.stop(); } catch (Exception ignored) {}
            if (thread != null && thread != Thread.currentThread()) {
                try { thread.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            try { rec.release(); } catch (Exception ignored) {}
        }
        if (micRec != null) {
            if (rec == null) try { micRec.stop(); } catch (Exception ignored) {}
            try { micRec.release(); } catch (Exception ignored) {}
        }
        stopOpus();
        // The next recording can have another rate
        stopAac();
    }

    private void stopOpus() {
        com.miroir.core.AudioCodec.Encoder o = opus;
        opus = null;
        pcm = null;
        if (o != null) o.stop();
        soundEnded("opus");
    }

    /**
     * The HTTPS port. It takes plain connections and starts TLS on those that ask for it, so the
     * same port also takes RTSP, which NVRs speak without TLS.
     */
    static final class TlsListener extends ServerSocket {
        final SSLSocketFactory tls;
        TlsListener(int port, SSLSocketFactory tls) throws IOException {
            super(port);
            this.tls = tls;
        }
    }

    /** Runs on the connection's own thread: a slow client can't hold up the next one. */
    private void route(Socket client, ServerSocket listener) {
        try {
            // Light speaks plain HTTP alone: nothing to tell apart
            if (Light.ON) { handleClient(client); return; }
            PortSniffer.Result r = PortSniffer.sniff(client, 5000);
            SSLSocketFactory tls = listener instanceof TlsListener ? ((TlsListener) listener).tls : null;
            switch (r.kind) {
                case RTSP: {
                    if (rtspOn) {
                        rtsp.serve(r.socket);
                    } else {
                        ErrorReporter.get().info(ErrorReporter.Source.NETWORK,
                            "RTSP from " + client.getInetAddress().getHostAddress() + ", but RTSP is off");
                        r.socket.close();
                    }
                    return;
                }
                case TLS:
                    // Without HTTPS, HTTP answers it as the bad request it is
                    handleClient(tls != null ? startTls(tls, r) : r.socket);
                    return;
                default:
                    if (tls != null) redirectToHttps(r.socket); else handleClient(r.socket);
            }
        } catch (IOException e) {
            try { client.close(); } catch (IOException ignored) {}
        }
    }

    /**
     * Plain HTTP while HTTPS is on, from an old link or a typed address: the same page, over HTTPS.
     * ONVIF's requests are answered as they are: NVRs speak plain HTTP to cameras, and each request
     * carries its own login.
     */
    private void redirectToHttps(Socket socket) {
        try {
            socket.setSoTimeout(5000);
            String head = readRequestHead(socket.getInputStream());
            if (head == null) { socket.close(); return; }
            String[] lines = head.split("\r\n");
            String[] parts = lines[0].split(" ");
            String target = parts.length >= 2 && parts[1].startsWith("/") ? parts[1] : "/";
            Map<String, String> headers = parseHeaders(lines);
            String path = target.contains("?") ? target.substring(0, target.indexOf('?')) : target;
            if (!knownHost(headers)) {
                sendHttpError(socket, 421, "Misdirected Request");
                return;
            }
            if (!Light.ON && path.startsWith("/onvif/")) {
                serveOnvif(socket, parts[0], path, head, headers);
                socket.close();
                return;
            }
            // Cast TVs refuse the self-signed certificate: they get the stream over plain HTTP
            String query = target.contains("?") ? target.substring(target.indexOf('?') + 1) : "";
            if (isCast(path, query)) {
                socket.setSoTimeout(0);
                serveFormat(path, socket, headers, query);
                return;
            }
            sendHttpError(socket, 301, "Moved Permanently", "Location: " + httpsLocation(headers.get("host"),
                socket.getLocalAddress().getHostAddress(), socket.getLocalPort(), target) + "\r\n");
        } catch (IOException e) {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    /** The scheme of the connection an ONVIF request came on, for the addresses in its answer. */
    private static final ThreadLocal<String> onvifScheme = new ThreadLocal<>(), onvifClient = new ThreadLocal<>();
    /** When each NVR's clock sync was last noted */
    private final Map<String, Long> clockSyncs = new java.util.concurrent.ConcurrentHashMap<>();

    /** Where to send a plain HTTP request: its own host and path, with https. Only safe characters of the host are kept. */
    static String httpsLocation(String host, String localIp, int port, String target) {
        if (host == null || host.isEmpty() || !host.matches("[A-Za-z0-9.\\-\\[\\]:]+")) {
            host = (localIp.contains(":") ? "[" + localIp + "]" : localIp) + ":" + port;
        }
        String path = target.replaceAll("[\\r\\n]", "");
        return "https://" + host + path;
    }

    /**
     * TLS as the server on a connection that asked for it. Peeked at, it's the connection itself.
     * Read from (unit tests on a computer), TLS goes on top of the replaying connection, which
     * gives it back the handshake's start.
     */
    private static Socket startTls(SSLSocketFactory tls, PortSniffer.Result r) throws IOException {
        javax.net.ssl.SSLSocket s = (javax.net.ssl.SSLSocket) tls.createSocket(r.socket,
            r.socket.getInetAddress().getHostAddress(), r.socket.getPort(), true);
        s.setUseClientMode(false);
        return s;
    }

    private void startHttpServer(int port) {
        // Making the HTTPS key takes a while the first time
        serverThread = new Thread(() -> {
            try {
                if (access().https() && httpsEnabled.get() && httpsUserCert.get() && access().refreshCertificate(this)) {
                    servedCert = certStamp();
                    sendBroadcast(new Intent(ACTION_CERT_CHANGED).setPackage(getPackageName()));
                }
                ServerSocket socket = openServer(port);
                serverSocket = socket;
                // The stream can have been stopped in the meantime
                if (Thread.currentThread().isInterrupted()) socket.close(); else acceptLoop(socket);
            } catch (Exception e) {
                // Also e.g. an unchecked ProviderException from AndroidKeyStore
                ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER, serverFailureMessage(port, e), e);
                abortSession();
            }
        }, "HttpServer");
        serverThread.setDaemon(true);
        serverThread.start();
    }

    /** A socket that was just closed can hold on to its port for a moment longer. */
    private ServerSocket reopenServer(int port) throws GeneralSecurityException, IOException {
        for (int tries = 0; ; tries++) {
            try {
                return openServer(port);
            } catch (BindException e) {
                if (tries == 20) throw e;
                try {
                    Thread.sleep(100);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** Listens on {@code port}, with or without TLS as the settings say. */
    private ServerSocket openServer(int port) throws GeneralSecurityException, IOException {
        ServerSocket socket = null;
        boolean servingUserCert = false;
        if (access().https() && httpsEnabled.get() && httpsUserCert.get()) {
            try {
                socket = new TlsListener(port, access().imported(this));
                servingUserCert = true;
            } catch (BindException e) {
                throw e;
            } catch (Exception e) {
                // Still serve HTTPS, with the self-signed certificate
                ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER,
                    "Couldn't use your certificate (" + e.getMessage()
                        + "), falling back to the self-signed one", e);
                socket = new TlsListener(port, access().selfSigned(false));
            }
        } else if (access().https() && httpsEnabled.get()) {
            try {
                socket = new TlsListener(port, access().selfSigned(false));
            } catch (BindException e) {
                throw e;
            } catch (Exception e) {
                // A broken or partial key makes setup fail: regenerate it once
                ErrorReporter.get().warn(ErrorReporter.Source.HTTP_SERVER,
                    "HTTPS key/socket setup failed, regenerating: " + e.getMessage());
                try {
                    socket = new TlsListener(port, access().selfSigned(true));
                } catch (BindException again) {
                    throw again;
                } catch (Exception again) {
                    // Some phones' keystores can't make or use the key: stream anyway, and say so,
                    // rather than not at all. The app turns its switch off to match
                    ErrorReporter.get().error(ErrorReporter.Source.HTTP_SERVER,
                        "This phone can't serve HTTPS with the built-in certificate (" + again.getMessage()
                            + "), so the stream is on HTTP. Import your own certificate under Network to use HTTPS", again);
                    httpsEnabled.set(false);
                    socket = new ServerSocket(port);
                    sendBroadcast(new Intent(ACTION_ADDRESS_KEPT).setPackage(getPackageName()));
                }
            }
        } else {
            socket = new ServerSocket(port);
        }
        ErrorReporter.get().info(ErrorReporter.Source.HTTP_SERVER,
            (!httpsEnabled.get() ? "Listening on port "
                : servingUserCert ? "Listening (HTTPS, your certificate) on port "
                : "Listening (HTTPS) on port ") + port);
        return socket;
    }

    /** Takes viewers in until the socket is closed. */
    private void acceptLoop(ServerSocket socket) {
        Thread thread = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Socket client = socket.accept();
                    perfAccepted.incrementAndGet();
                    java.net.InetAddress from = client.getInetAddress();
                    NetworkGate.Verdict verdict = gate.check(client.getLocalAddress(), from);
                    if (verdict != NetworkGate.Verdict.ALLOWED) {
                        turnAway(client, from, verdict);
                        continue;
                    }
                    // A page uses a handful of connections; far more from one address is a loop or a flood
                    if (connectionsFrom(from, 1) > MAX_CONNECTIONS_PER_ADDRESS) {
                        connectionsFrom(from, -1);
                        refuse(client, "too many connections from " + from.getHostAddress());
                        continue;
                    }
                    try {
                        httpPool.execute(() -> {
                            try { route(client, socket); } finally { connectionsFrom(from, -1); }
                        });
                    } catch (java.util.concurrent.RejectedExecutionException full) {
                        connectionsFrom(from, -1);
                        refuse(client, "too many connections");
                    }
                } catch (IOException e) {
                    if (socket.isClosed()) break;
                    ErrorReporter.get().warn(ErrorReporter.Source.HTTP_SERVER, "Accept error: " + e.getMessage());
                }
            }
        }, "HttpAccept");
        thread.setDaemon(true);
        thread.start();
    }

    static final int MAX_CONNECTIONS = 96, MAX_CONNECTIONS_PER_ADDRESS = 32;
    // Threads are reused for the short requests; streams keep theirs. Past the cap, new ones are refused
    private final java.util.concurrent.ThreadPoolExecutor httpPool = new java.util.concurrent.ThreadPoolExecutor(
        0, MAX_CONNECTIONS, 30, TimeUnit.SECONDS, new java.util.concurrent.SynchronousQueue<>(), r -> {
            Thread t = new Thread(r, "HttpClient");
            t.setDaemon(true);
            return t;
        });
    private final Map<java.net.InetAddress, Integer> openFrom = new HashMap<>();
    private long refusedLoggedAt;

    /** Adds {@code change} to the connections open from {@code from} and returns the new count. */
    private int connectionsFrom(java.net.InetAddress from, int change) {
        synchronized (openFrom) {
            Integer was = openFrom.get(from);
            int next = (was == null ? 0 : was) + change;
            if (next > 0) openFrom.put(from, next); else openFrom.remove(from);
            return Math.max(next, 0);
        }
    }

    /** Closed at once, as if the phone weren't there; the log says why, once a minute for each address. */
    private void turnAway(Socket client, java.net.InetAddress from, NetworkGate.Verdict verdict) {
        perfRefused.incrementAndGet();
        try { client.close(); } catch (IOException ignored) {}
        long now = android.os.SystemClock.uptimeMillis();
        synchronized (turnedAway) {
            Long last = turnedAway.get(from);
            if (last != null && now - last < 60_000) return;
            if (turnedAway.size() > 256) turnedAway.clear();
            turnedAway.put(from, now);
        }
        ErrorReporter.get().warn(ErrorReporter.Source.HTTP_SERVER, turnAwayMessage(from, verdict, gate.kindFor(client.getLocalAddress())));
    }

    static String turnAwayMessage(java.net.InetAddress from, NetworkGate.Verdict verdict, NetworkGate.Kind kind) {
        String who = "Turned away " + from.getHostAddress() + ": ";
        if (verdict == NetworkGate.Verdict.INTERNET) return who + "it's from the internet, which is off under Networks";
        String over;
        switch (kind) {
            case WIFI:     over = "Wi-Fi"; break;
            case ETHERNET: over = "Ethernet"; break;
            case HOTSPOT:  over = "the hotspot"; break;
            case VPN:      over = "a VPN"; break;
            case MOBILE:   over = "mobile data"; break;
            default:       over = "another network"; break;
        }
        return who + "it came in over " + over + ", which is off under Networks";
    }

    private final NetworkGate gate = new NetworkGate();
    private final Map<java.net.InetAddress, Long> turnedAway = new HashMap<>();

    private void refuse(Socket client, String why) {
        perfRefused.incrementAndGet();
        try { client.close(); } catch (IOException ignored) {}
        long now = android.os.SystemClock.uptimeMillis();
        // Said once a minute at most: a flood would fill the log
        if (now - refusedLoggedAt > 60_000) {
            refusedLoggedAt = now;
            ErrorReporter.get().warn(ErrorReporter.Source.HTTP_SERVER, "Refused a connection: " + why);
        }
    }

    static String serverFailureMessage(int port, Exception e) {
        if (e instanceof BindException) return bindFailureMessage(port, e.getMessage());
        if (e instanceof GeneralSecurityException) return "Failed to set up HTTPS certificate: " + e.getMessage();
        return "Server error: " + e.getMessage();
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

    // Everything else gets the viewer page, or the PIN page in front of it
    private static final java.util.Set<String> STREAM_PATHS = new java.util.HashSet<>(java.util.Arrays.asList(
        "/stream", "/audio", "/video.mp4", "/video.h264", "/audio.webm", "/events", "/ping", "/control",
        "/snapshot.jpg"));

    // ----- Modules: what the service offers them (Hub) -----

    /** The modules that need H.264 now, such as a TV target playing */
    private static final java.util.Set<String> h264Needed = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    /** The modules using the live MP4 link */
    private static final java.util.Set<String> liveUsers = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    /** What TVs load the stream with instead of the PIN or password; new for each round */
    private static volatile String liveToken;
    /** H.264 as chosen in the app, before RTSP or a module asks for it */
    private static volatile boolean userH264;
    /** The encoder picked in the app (h264, h265), or null for MJPEG */
    private static volatile String askedEncoder;
    /** When a rebuild last ended the live streams */
    static volatile long tvStreamsCut;
    private volatile Thread rebuildThread;

    private final com.miroir.core.Hub hub = new com.miroir.core.Hub() {
        @Override public Recording recording(Socket socket) {
            if (!canRecordSound()) { sendHttpError(socket, 501, "Audio requires Android 10+"); return null; }
            // Audio is off for this session: say so instead of an open, silent connection
            if (audioRecord == null) { sendHttpError(socket, 503, "Audio not enabled"); return null; }
            return new Recording(currentAudioRate, audioChannels.get(), currentAudioBits);
        }

        @Override public Context context() { return MiroirService.this; }

        @Override public void needH264(String who, boolean need) {
            boolean changed = need ? h264Needed.add(who) : h264Needed.remove(who);
            if (!changed) return;
            // On the rebuild thread already (a TV asked for it): now, before the TV loads the stream
            if (Thread.currentThread() == rebuildThread) useH264ForModules();
            else if (rebuildExecutor != null) rebuildExecutor.execute(MiroirService.this::useH264ForModules);
        }

        @Override public com.miroir.core.Rtsp.Feed rtpFeed() { return rtspFeed; }

        @Override public void pushing(String who, boolean on) {
            boolean changed = on ? pushers.add(who) : pushers.remove(who);
            if (!changed) return;
            onH264ViewersChanged(on);
            onAudioListenersChanged(on);
        }

        @Override public String liveUrl(java.net.InetAddress phone, String who) {
            synchronized (liveUsers) {
                if (liveToken == null) {
                    byte[] b = new byte[16];
                    new java.security.SecureRandom().nextBytes(b);
                    StringBuilder t = new StringBuilder();
                    for (byte x : b) t.append(String.format(Locale.ROOT, "%02x", x));
                    liveToken = t.toString();
                }
                liveUsers.add(who);
            }
            String ip = phone.getHostAddress();
            if (ip.contains("%")) ip = ip.substring(0, ip.indexOf('%'));
            if (ip.contains(":")) ip = "[" + ip + "]";
            return "http://" + ip + ":" + servedPort + "/live.mp4?cast=" + liveToken + (audioEnabled.get() ? "&audio=aac" : "");
        }

        @Override public void doneWithLive(String who) {
            synchronized (liveUsers) {
                liveUsers.remove(who);
                if (liveUsers.isEmpty()) liveToken = null;
            }
        }

        @Override public long streamsCut() { return tvStreamsCut; }

        @Override public boolean soundOnly() { return soundOnly; }

        @Override public void tvsChanged() {
            sendBroadcast(new Intent(ACTION_CASTS_CHANGED).setPackage(getPackageName()));
        }

        @Override public Video awaitVideo(Socket socket) throws InterruptedException {
            try {
                com.miroir.core.VideoCodec.Encoder s = awaitH264(socket);
                return s == null || s.config() == null ? null : new Video(s.config(), s.width(), s.height(), s.codecString());
            } catch (IOException e) {
                return null;
            }
        }

        @Override public void requestKeyframe() {
            com.miroir.core.VideoCodec.Encoder s = h264;
            if (s != null) s.requestKeyframe();
        }

        @Override public boolean paused() { return paused.get(); }

        @Override public boolean streaming() { return isStreamActive(); }

        @Override public byte[] page(String query, Map<String, String> headers, boolean gzip) throws IOException {
            return pageBytes(languageChoice(query, headers), gzip);
        }

        @Override public String pageState() {
            StringBuilder head = new StringBuilder()
                .append("data:").append(sessionJson(sessionId.get())).append("\n\n")
                .append("data:{\"type\":\"pause\",\"on\":").append(paused.get()).append("}\n\n")
                .append("data:").append(screenJson()).append("\n\n")
                .append("data:").append(controlJson()).append("\n\n")
                .append("data:").append(cameraJson()).append("\n\n");
            for (ErrorReporter.AppError err : ErrorReporter.get().getRecentErrors()) {
                head.append("data:{\"type\":\"error\",\"error\":").append(err.toJson()).append("}\n\n");
            }
            return head.toString();
        }

        @Override public long[] counters() { return new long[]{framesEncoded.get(), bytesSent.get(), frameBytes.get()}; }

        @Override public String heartbeat(float fps, long kbps, long bytesPerFrame, Socket socket, Map<String, String> headers) {
            String forwarded = Viewers.forwardedFor(headers);
            return pingJson(fps, kbps, bytesPerFrame, socket, forwarded != null ? forwarded : socket.getInetAddress().getHostAddress());
        }

        @Override public String pictureCodec() { return !running ? null : sessionH264 ? sessionEncoder() : "jpeg"; }

        @Override public com.miroir.core.JpegFrames.Frame awaitJpeg(long lastSeq, boolean fresh) throws InterruptedException {
            // A browser shows a part only once the next one's headers arrive: when the screen
            // stops changing, the last picture would wait for the keep-alive, seconds later.
            // Sent again shortly after, it shows at once.
            // Below a frame a second, no more often than the frames: on e-ink each one is a repaint
            return awaitFrame(lastSeq, fresh ? FRAME_SETTLE_MS : keepaliveMs(frameMs()));
        }

        @Override public int jpegsMade() { return framesEncoded.get(); }

        @Override public byte[] snapshot() throws InterruptedException {
            return sessionH264 ? h264Snapshot() : mjpegSnapshot();
        }

        @Override public com.miroir.core.SoundTrack sound(String codec) {
            if ("aac".equals(codec)) return startAac();
            com.miroir.core.AudioCodec.Encoder o = opus;
            return o != null && codec.equals(o.track().codec) ? o.track() : null;
        }

        @Override public void soundWanted(String codec, boolean wanted) {
            if (!"aac".equals(codec)) return;
            aacWanted = wanted;
            mainHandler.removeCallbacks(stopAacIfUnused);
            // A page reloading comes back within seconds: the encoder waits for it a little
            if (!wanted) mainHandler.postDelayed(stopAacIfUnused, 10_000);
        }

        @Override public void viewersChanged(boolean needKeyframe) {
            onH264ViewersChanged(needKeyframe);
            Handler h = imageHandler;
            if (h != null && !sessionH264) h.post(MiroirService.this::encodePendingOrRequestFrame);
            onAudioListenersChanged(needKeyframe);
        }

        @Override public int viewerJoined(Socket socket, Map<String, String> headers, String what) {
            return Viewers.add(socket.getInetAddress().getHostAddress(), headers, what);
        }

        @Override public void viewerLeft(int viewer) { Viewers.remove(viewer); }

        @Override public void httpError(Socket socket, int code, String text) { sendHttpError(socket, code, text); }

        @Override public void event(String text) {
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, text);
        }
    };

    /** The TV targets this build has */
    static java.util.List<com.miroir.core.TvTarget> tvTargets() { return com.miroir.core.Modules.of(com.miroir.core.TvTarget.class); }

    static boolean casting() {
        for (com.miroir.core.TvTarget t : tvTargets()) if (!t.playing().isEmpty()) return true;
        return false;
    }

    /** The addresses apps open themselves (the links module's); the viewer page uses them too. */
    static java.util.Set<String> links() {
        com.miroir.core.DirectLinks m = com.miroir.core.Modules.first(com.miroir.core.DirectLinks.class);
        return m != null ? m.links() : java.util.Collections.emptySet();
    }

    /** What an app may ask for directly in any build: turned away when links are left out. */
    private static final java.util.Set<String> APP_PATHS = new java.util.HashSet<>(java.util.Arrays.asList(
        "/stream", "/snapshot.jpg", "/video.mp4", "/live.mp4", "/audio"));

    /**
     * Why a request is turned away, or null. The viewer page marks its own requests (from=page)
     * and goes by Browsers; an app opening one of {@link #links} goes by Direct links. TVs and
     * NVRs get theirs either way.
     */
    static String refusal(String path, String query, boolean browsers, boolean links) {
        if (forTargets(path, query)) return null;
        if ((APP_PATHS.contains(path) || links().contains(path)) && !"page".equals(extractQueryParam(query, "from"))) {
            return links && links().contains(path) ? null : "Direct links are turned off on this device";
        }
        return browsers ? null : "Browsers are turned off on this device";
    }

    /** With browsers off, what still answers: a TV's stream, and what ONVIF hands NVRs. */
    static boolean forTargets(String path, String query) {
        if (isCast(path, query)) return true;
        return onvifEnabled.get() && ("/snapshot.jpg".equals(path) || "/stream".equals(path) || "/video.mp4".equals(path));
    }

    static boolean isCast(String path, String query) {
        String token = liveToken;
        String given = extractQueryParam(query, "cast");
        return "/live.mp4".equals(path) && token != null && given != null
            && java.security.MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }

    /** A TV asked for along with the start waits for the stream, up to 15 s. */
    private void castWhenRunning(Intent i, int tries) {
        if (running) {
            captureExecutor.execute(() -> rebuildExecutor.execute(() -> onCast(i)));
        } else if (tries > 0 && ACTION_CAST.equals(i.getAction())) {
            new Handler(android.os.Looper.getMainLooper()).postDelayed(() -> castWhenRunning(i, tries - 1), 500);
        }
    }

    /** Hands a play or stop to the TV target it's for; a stop without a target stops every one. */
    private void onCast(Intent i) {
        if (!running) return;
        String key = i.getStringExtra(EXTRA_CAST_HOST);
        String kind = i.getStringExtra(EXTRA_CAST_KIND);
        if (ACTION_CAST_STOP.equals(i.getAction())) {
            for (com.miroir.core.TvTarget t : tvTargets()) t.stop(key);
            return;
        }
        if (sessionH264 && !CODEC_H264.equals(sessionEncoder())) {
            // The TVs are sent H.264 (MP4, HLS): in H.265 they'd get nothing
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "Cast and DLNA TVs take H.264 only: pick H.264 in Picture");
            sendBroadcast(new Intent(ACTION_CASTS_CHANGED).setPackage(getPackageName()));
            return;
        }
        com.miroir.core.Module m = com.miroir.core.Modules.find(kind != null ? kind : "cast");
        if (m instanceof com.miroir.core.TvTarget) {
            ((com.miroir.core.TvTarget) m).play(key, i.getIntExtra(EXTRA_CAST_PORT, 0), i.getStringExtra(EXTRA_CAST_NAME));
        }
    }

    /** Modules may need H.264; once none does, the codec chosen in the app comes back. */
    private void useH264ForModules() {
        if (!running) return;
        String codec = wantedCodec();
        if (codec.equals(videoCodec.get())) return;
        videoCodec.set(codec);
        DisplayMetrics m = new DisplayMetrics();
        Display d = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        if (d == null) return;
        d.getRealMetrics(m);
        safeRebuild(m.widthPixels, m.heightPixels, true);
        ErrorReporter.get().info(ErrorReporter.Source.NETWORK,
            CODEC_H264.equals(codec) ? "Casting: the stream is in H.264 for the TV" : "Casting over: back to MJPEG");
    }

    private static String codecName(String codec) { return "h265".equals(codec) ? "H.265" : "H.264"; }

    private static String wantedCodec() {
        // An encoder picked (H.265 too) stays: what takes H.264 only says so
        String asked = askedEncoder;
        if (asked != null) return asked;
        return userH264 || rtspEnabled.get() || rtmpEnabled.get() || whipEnabled.get() || !pushes.isEmpty() || !h264Needed.isEmpty() ? CODEC_H264 : CODEC_MJPEG;
    }

    private void stopCasts() {
        for (com.miroir.core.TvTarget t : tvTargets()) t.stop(null);
    }

    private void handleClient(Socket socket) {
        boolean kept = false;
        try {
          // A connection kept open after a quick answer (the page's /ping) takes its next request here
          while (true) {
            socket.setSoTimeout(kept ? KEEP_ALIVE_MS : 5000);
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
            if (!knownHost(headers)) {
                sendHttpError(socket, 421, "Misdirected Request: open Miroir by the phone's address or miroir.local,"
                    + " or set a PIN or password to reach it by another name");
                return;
            }
            String counted = path.length() > 1 && path.indexOf('/', 1) < 0 ? path.substring(1).replaceAll("\\W", "_") : "other";
            if (path.equals("/")) counted = "page";
            AtomicLong n = perfRequests.get(counted);
            if (n == null) { perfRequests.putIfAbsent(counted, new AtomicLong()); n = perfRequests.get(counted); }
            n.incrementAndGet();
            if (!Light.ON && path.startsWith("/onvif/")) {
                serveOnvif(socket, parts[0], path, request, headers);
                return;
            }
            socket.setSoTimeout(0);
            String refused = refusal(path, query, browsersEnabled.get(), directLinks.get());
            if (refused != null) {
                sendHttpError(socket, 403, refused);
                return;
            }
            // The headset view's code: the same for everyone and nothing private in it, so no PIN
            if ("/vr.js".equals(path) && Light.route(this, path)) { servePage(path, socket, headers, query); return; }

            if (!checkAuth(socket, path, query, headers)) return;

            // Light answers only what is on its list, and gives the viewer page for the rest
            if (soundOnly && running && isPicturePath(path)) {
                sendHttpError(socket, 503, "Sound only: no picture is streamed, see /audio");
                return;
            }
            switch (Light.route(this, path) ? path : "/") {
                case "/events": servePage(path, socket, headers, query); break;
                case "/ping":
                    heardFit(query);
                    String connection = headers.get("connection");
                    boolean keep = connection == null || !connection.toLowerCase(Locale.ROOT).contains("close");
                    if (servePing(socket, keep)) { kept = true; continue; }
                    break;
                case "/control": if (!Light.ON) serveControl(socket, headers); break;
                default:
                    if (!serveFormat(path, socket, headers, query)) servePage("/", socket, headers, query);
                    break;
            }
            return;
          }
        } catch (java.net.SocketTimeoutException e) {
            // A kept connection the browser didn't use again is no news
            if (!kept) ErrorReporter.get().info(ErrorReporter.Source.NETWORK,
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

    boolean isAuthorized(String query, Map<String, String> headers) { return access().authorized(rtspLogin(), query, headers); }

    /** Who may watch: the PIN, login, lockout and HTTPS. Every build has it. */
    static com.miroir.core.Access access() {
        java.util.List<com.miroir.core.Access> a = com.miroir.core.Modules.of(com.miroir.core.Access.class);
        if (a.isEmpty()) throw new IllegalStateException("No access module in this build");
        return a.get(0);
    }

    /** Lets an authorized request through, otherwise answers it and returns false. */
    private boolean checkAuth(Socket socket, String path, String query, Map<String, String> headers) throws IOException {
        // A TV's one-time link: Cast and DLNA don't go through Access (TvTarget)
        if (isCast(path, query)) return true;
        com.miroir.core.Access.Answer a = access().check(rtspLogin(), AuthLimiter.keyFor(socket.getInetAddress()),
            !STREAM_PATHS.contains(path), path, query, headers);
        switch (a.verdict) {
            case LET:        return true;
            case LOGIN_PAGE: serveLogin(socket, query, headers, a.wrong, a.blockedMs); break;
            case BLOCKED:    sendHttpError(socket, 429, "Too Many Requests", "Retry-After: " + (a.blockedMs + 999) / 1000 + "\r\n"); break;
            case ASK_LOGIN:  sendHttpError(socket, 401, "Unauthorized", "WWW-Authenticate: Basic realm=\"Miroir\"\r\n"); break;
            default:         sendAuthChallenge(socket, headers.containsKey("x-miroir-probe")); break;
        }
        return false;
    }

    private void serveLogin(Socket socket, String query, Map<String, String> headers, boolean wrongPin, long blockedMs)
            throws IOException {
        int minutes = (int) ((blockedMs + 59_999) / 60_000);
        byte[] body = viewerPage().renderLogin(languageChoice(query, headers), extractQueryParam(query, "lang"),
            wrongPin, minutes).getBytes(StandardCharsets.UTF_8);
        sendPage(socket, blockedMs > 0 ? "429 Too Many Requests" : "403 Forbidden",
            blockedMs > 0 ? "Retry-After: " + (blockedMs + 999) / 1000 + "\r\n" : "", body);
    }

    /**
     * What a cancelled password prompt leaves on screen. It looks now and then whether the password
     * was turned off, or typed in another tab, and opens the stream by itself.
     */
    static final String UNAUTHORIZED_PAGE = "<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width\">"
        + "<meta name=color-scheme content=dark><title>Miroir</title>"
        + "<body style=\"background:#000;color:#d7dbe3;font:15px system-ui,sans-serif;text-align:center;padding:20vh 24px\">"
        + "<h1>401</h1><p>Reload the page to sign in.</p>"
        + "<script>setInterval(function(){if(!window.fetch||document.hidden)return;"
        + "fetch(\"/ping\",{cache:\"no-store\",headers:{\"X-Miroir-Probe\":\"1\"}})"
        + ".then(function(r){if(r.ok)location.reload();},function(){});},3000);</script>";

    /** A page's own check gets no challenge: the browser would ask for the password every time. */
    private void sendAuthChallenge(Socket socket, boolean probe) {
        try {
            if (authMode.get() == AuthMode.BASIC) {
                byte[] body = UNAUTHORIZED_PAGE.getBytes(StandardCharsets.UTF_8);
                PrintStream ps = new PrintStream(socket.getOutputStream());
                ps.print("HTTP/1.1 401 Unauthorized\r\n");
                if (!probe) ps.print("WWW-Authenticate: Basic realm=\"Miroir\"\r\n");
                ps.print("Content-Type: text/html; charset=utf-8\r\nContent-Length: " + body.length + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n");
                ps.write(body);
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

    static boolean constantTimeEquals(String a, String b) { return com.miroir.core.Login.same(a, b); }

    private void sendHttpError(Socket socket, int code, String text) { sendHttpError(socket, code, text, ""); }

    private void sendHttpError(Socket socket, int code, String text, String extraHeaders) {
        try {
            String body = "<h1>" + code + " " + text + "</h1>";
            PrintStream ps = new PrintStream(socket.getOutputStream());
            ps.print("HTTP/1.1 " + code + " " + text + "\r\n" + extraHeaders);
            ps.print("Content-Type: text/html\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n");
            ps.print(body);
            ps.flush();
            socket.close();
        } catch (IOException ignored) {}
    }

    /** Empty reply the page times to show the round trip to the phone. */
    /** How long a connection kept open waits for its next request. The page asks every 2 seconds. */
    static final int KEEP_ALIVE_MS = 10_000;

    /**
     * Answers and keeps the connection for the next request: a new one every 2 seconds per page
     * was a TCP (and with HTTPS a TLS) handshake each time. Returns false if the connection is gone.
     */
    private boolean servePing(Socket socket, boolean keep) {
        try {
            OutputStream os = socket.getOutputStream();
            os.write(("HTTP/1.1 204 No Content\r\nCache-Control: no-store\r\nTiming-Allow-Origin: *\r\n"
                + (keep ? "Connection: keep-alive\r\nKeep-Alive: timeout=" + KEEP_ALIVE_MS / 1000 : "Connection: close")
                + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
            if (keep) return true;
        } catch (IOException ignored) {
        }
        try { socket.close(); } catch (IOException ignored) {}
        return false;
    }

    /**
     * Without a login, only names no outside website can have: else a site could point its own
     * name at the phone (DNS rebinding) and read the stream as if it were the phone's page. With
     * a login, or HTTPS with the user's own certificate (where the browser checks the name), any.
     */
    private boolean knownHost(Map<String, String> headers) {
        return authMode.get() != AuthMode.NONE || (httpsEnabled.get() && httpsUserCert.get())
            || com.miroir.core.Lan.isLocalName(headers.get("host"));
    }

    /** The WebSocket a viewer controls the phone through, while control is on. */
    private void serveControl(Socket socket, Map<String, String> headers) throws IOException {
        String key = headers.get("sec-websocket-key");
        if (!"websocket".equalsIgnoreCase(headers.get("upgrade")) || key == null
                || !"13".equals(headers.get("sec-websocket-version"))) {
            sendHttpError(socket, 400, "Bad Request");
            return;
        }
        // Only with your own certificate does a browser check that a name really is the phone's
        boolean anyHost = authMode.get() != AuthMode.NONE || (httpsEnabled.get() && httpsUserCert.get());
        RemoteControl remote = remoteControl();
        if (remote == null || !control.available() || !remote.sameSite(headers, anyHost)) {
            sendHttpError(socket, 403, "Forbidden");
            return;
        }
        try {
            socket.setTcpNoDelay(true);
            // Two of these in a row without an answer and the viewer is gone
            socket.setSoTimeout(5000);
            OutputStream os = socket.getOutputStream();
            os.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + remote.acceptKey(key) + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            os.flush();
            // Limited by the connection's own address; named by the one a proxy passed on
            String direct = socket.getInetAddress().getHostAddress(), forwarded = Viewers.forwardedFor(headers);
            control.serve(socket.getInputStream(), os, socket,
                AuthLimiter.keyFor(socket.getInetAddress()), forwarded != null ? forwarded : direct);
        } catch (IOException ignored) {
            // Viewer went away
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private void onControlAction(String action, Intent intent) {
        switch (action) {
            case ACTION_CONTROL_RIGHTS:
                RemoteControl.Rights rights = Light.ON ? RemoteControl.Rights.NONE
                    : RemoteControl.Rights.parse(intent.getStringExtra(EXTRA_CONTROL));
                controlRights = rights;
                control.setRights(rights);
                holdWireless(running ? rights : RemoteControl.Rights.NONE);
                break;
            case ACTION_CONTROL_ALLOW:
            case ACTION_CONTROL_DENY:
                control.answer(intent.getIntExtra(EXTRA_CONTROL_ID, 0), ACTION_CONTROL_ALLOW.equals(action));
                break;
            case ACTION_CONTROL_STOP:
                // With Unlimited the viewer could take control again right away
                Settings settings = new Settings(this);
                if (RemoteControl.Rights.parse(settings.getString(Settings.KEY_CONTROL, null)) == RemoteControl.Rights.UNLIMITED) {
                    settings.putString(Settings.KEY_CONTROL, RemoteControl.Rights.REQUEST.name());
                }
                control.setRights(RemoteControl.Rights.REQUEST);
                control.stopControl();
                break;
            default: break;
        }
    }

    /** The debugging connection is only open while a viewer could use it. */
    private void holdWireless(RemoteControl.Rights rights) {
        RemoteControl remote = remoteControl();
        if (remote == null) return;
        if (rights != RemoteControl.Rights.NONE) remote.holdWireless(this, this); else remote.releaseWireless(this);
    }

    private String controlJson() {
        return "{\"type\":\"control\",\"on\":" + control.available() + ",\"why\":\"" + controlWhy() + "\"}";
    }

    /** What stands in the way of control, for the page to explain; "partial" if it only lacks some features. */
    private String controlWhy() {
        if (!getResources().getBoolean(R.bool.control_supported)) return "unsupported";
        // The camera alone: there is no screen to control, and the camera needs nothing more
        if (cameraMode == Compositor.INSTEAD) return controlRights == RemoteControl.Rights.NONE ? "disabled" : "";
        if (control.rights() == RemoteControl.Rights.NONE) return "disabled";
        RemoteControl remote = remoteControl();
        if (remote == null) return "unsupported";
        RemoteControl.Wireless wireless = remote.wireless(this);
        if (remote.hasInput()) {
            return wireless == RemoteControl.Wireless.ON || wireless == RemoteControl.Wireless.UNSUPPORTED ? "" : "partial";
        }
        switch (wireless) {
            case OFF:
            case ON:
            case CONNECTING:    return "connecting";
            case DEBUGGING_OFF: return "debugging_off";
            case NOT_FOUND:     return "not_found";
            case PAIRING_LOST:  return "unpaired";
            default:            return "permission";
        }
    }

    private void onControlChanged() {
        pushSseEvent(controlJson());
        updateNotification();
        sendControlBroadcast();
    }

    private void sendControlBroadcast() { sendBroadcast(new Intent(ACTION_CONTROL_CHANGED).setPackage(getPackageName())); }

    private PendingIntent controlAnswer(String action, int id) {
        return PendingIntent.getService(this, 2, new Intent(this, MiroirService.class).setAction(action)
            .putExtra(EXTRA_CONTROL_ID, id), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void showControlRequest(int id, String who) {
        controlRequest = new ControlRequest(id, who);
        Notification n = new NotificationCompat.Builder(this, CONTROL_CHANNEL_ID)
            .setContentTitle(getString(R.string.control_request_title))
            .setContentText(getString(R.string.control_request_text, who))
            .setSmallIcon(R.drawable.ic_notification)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .addAction(new NotificationCompat.Action.Builder(0, getString(R.string.deny),
                controlAnswer(ACTION_CONTROL_DENY, id)).build())
            // Not from the lock screen by whoever picks up the phone
            .addAction(new NotificationCompat.Action.Builder(0, getString(R.string.allow),
                controlAnswer(ACTION_CONTROL_ALLOW, id)).setAuthenticationRequired(true).build())
            .setDeleteIntent(controlAnswer(ACTION_CONTROL_DENY, id))
            .setTimeoutAfter(RemoteControl.ASK_MS)
            .build();
        try {
            getSystemService(NotificationManager.class).notify(CONTROL_NOTIFICATION_ID, n);
        } catch (RuntimeException e) {
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Control request not shown: " + e.getMessage());
        }
        sendControlBroadcast();
    }

    private void hideControlRequest() {
        controlRequest = null;
        getSystemService(NotificationManager.class).cancel(CONTROL_NOTIFICATION_ID);
        sendControlBroadcast();
    }


    /** Starts or stops taking RTSP on the web port, to match the settings. */
    private synchronized void syncRtsp() {
        if (Light.ON) return;
        if (rtsp == null) rtsp = rtspModule();
        boolean on = rtsp != null && running && rtspEnabled.get();
        if (rtspOn && !on) {
            rtspOn = false;
            rtsp.stop();
        } else if (!rtspOn && on) {
            rtsp.start(rtspFeed);
            rtspOn = true;
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "RTSP on the web port");
        }
    }

    /** Starts, moves or stops the pushes (RTMP, WHIP) to match the settings. */
    private synchronized void syncPush() {
        if (Light.ON) return;
        for (com.miroir.core.Push p : pushTargets()) {
            if (running && rtmpEnabled.get() && "rtmp".equals(p.id())) p.start(rtmpUrl, rtmpKey);
            else if (running && whipEnabled.get() && "whip".equals(p.id())) p.start(whipUrl, whipToken);
            else if (running && pushes.containsKey(p.id())) p.start(pushes.get(p.id())[0], pushes.get(p.id())[1]);
            else p.stop();
        }
    }

    /** The pushes on, from {@link #EXTRA_PUSHES}. */
    static java.util.Map<String, String[]> readPushes(String json) {
        java.util.Map<String, String[]> out = new java.util.HashMap<>();
        if (json == null) return out;
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String id = it.next();
                org.json.JSONObject p = o.optJSONObject(id);
                if (id.equals("rtmp") || id.equals("whip") || p == null || !p.optBoolean("on")) continue;
                String url = p.optString("url").trim();
                if (!url.isEmpty()) out.put(id, new String[]{url, p.optString("key").trim()});
            }
        } catch (org.json.JSONException e) {
            ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "Push settings unreadable");
        }
        return out;
    }

    /** The whip module, null in builds without it. */
    static com.miroir.core.Push whip() {
        com.miroir.core.Module m = com.miroir.core.Modules.find("whip");
        return m instanceof com.miroir.core.Push ? (com.miroir.core.Push) m : null;
    }

    static java.util.List<com.miroir.core.Push> pushTargets() { return com.miroir.core.Modules.of(com.miroir.core.Push.class); }
    private static String nonNull(String s) { return s == null ? "" : s.trim(); }

    /** Starts, restarts or stops ONVIF discovery to match the settings and the address. */
    private synchronized void syncOnvif() {
        if (Light.ON) return;
        boolean on = running && onvifEnabled.get();
        String at = httpsEnabled.get() + ":" + savedPort;
        if (onvif == null) onvif = onvifModule();
        if (onvif == null) return;
        if (discoveryOn && (!on || !at.equals(discoveryAt))) {
            onvif.stop();
            discoveryOn = false;
        }
        if (on && !discoveryOn) {
            onvif.start(this, new Settings(this).deviceId(), Build.MANUFACTURER + " " + Build.MODEL, httpsEnabled.get(), savedPort);
            discoveryOn = true;
            discoveryAt = at;
        }
    }

    /** Follows the phone's networks while streaming, so mDNS and discovery are heard on the ones it has now. */
    private void watchNetworks(boolean on) {
        if (on == (networkWatch != null)) return;
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        if (cm == null) return;
        if (on && networkWatch == null) {
            networkShape = networkShape();
            android.net.ConnectivityManager.NetworkCallback watch = new android.net.ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(android.net.Network n) { networksMayHaveChanged(); }
                @Override public void onLost(android.net.Network n) { networksMayHaveChanged(); }
                @Override public void onLinkPropertiesChanged(android.net.Network n, android.net.LinkProperties lp) { networksMayHaveChanged(); }
            };
            // Every network, VPNs and Wi-Fi without internet included
            android.net.NetworkRequest all = new android.net.NetworkRequest.Builder()
                .removeCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .removeCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();
            try {
                cm.registerNetworkCallback(all, watch);
                networkWatch = watch;
            } catch (RuntimeException e) {
                ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Can't follow network changes: " + e.getMessage());
            }
        } else if (!on && networkWatch != null) {
            try { cm.unregisterNetworkCallback(networkWatch); } catch (RuntimeException ignored) {}
            networkWatch = null;
            mainHandler.removeCallbacks(networksSettled);
        }
    }

    /** Changes come in bursts (a VPN going up changes several networks): act once they have settled. */
    private void networksMayHaveChanged() {
        mainHandler.removeCallbacks(networksSettled);
        mainHandler.postDelayed(networksSettled, 1500);
    }

    /** Runs on rebuildExecutor. Starts mDNS and discovery again if the networks they listen on changed. */
    private void onNetworksChanged() {
        if (!running) return;
        String shape = networkShape();
        if (shape.equals(networkShape)) return;
        networkShape = shape;
        ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Networks changed, announcing the stream on them again");
        if (mdns != null) startMdns(savedPort);
        synchronized (this) {
            if (discoveryOn) {
                onvif.stop();
                discoveryOn = false;
            }
        }
        syncOnvif();
    }

    /** Answers as miroir.local, when this build has mDNS. */
    private void startMdns(int port) {
        mdns = mdnsModule();
        if (mdns != null) mdns.start(this, "miroir", port, httpsEnabled.get());
    }

    static com.miroir.core.Mdns mdnsModule() {
        java.util.List<com.miroir.core.Mdns> m = com.miroir.core.Modules.of(com.miroir.core.Mdns.class);
        return m.isEmpty() ? null : m.get(0);
    }

    /** The networks a viewer could be on, with their addresses, to tell when they change. */
    private static String networkShape() {
        StringBuilder b = new StringBuilder();
        try {
            for (com.miroir.core.Lan.Iface i : com.miroir.core.Lan.interfaces()) {
                b.append(i.nif.getName()).append(' ').append(i.v4).append(' ').append(i.v6).append(';');
            }
        } catch (IOException e) {
            return "";
        }
        return b.toString();
    }

    /** ONVIF's SOAP requests: they carry their own login, so they skip the page's. */
    private void serveOnvif(Socket socket, String method, String path, String request, Map<String, String> headers) throws IOException {
        if (onvif == null) onvif = onvifModule();
        com.miroir.core.OnvifCamera camera = onvif;
        if (camera == null || !onvifEnabled.get()) { sendHttpError(socket, 404, "Not Found"); return; }
        if (!"POST".equals(method)) { sendHttpError(socket, 405, "Method Not Allowed", "Allow: POST\r\n"); return; }
        int length;
        try {
            length = Integer.parseInt(String.valueOf(headers.get("content-length")).trim());
        } catch (NumberFormatException e) {
            sendHttpError(socket, 411, "Length Required");
            return;
        }
        if (length < 0 || length > 64 * 1024) { sendHttpError(socket, 413, "Payload Too Large"); return; }
        ByteArrayOutputStream body = new ByteArrayOutputStream(length);
        int split = request.indexOf("\r\n\r\n");
        if (split >= 0) body.write(request.substring(split + 4).getBytes(StandardCharsets.UTF_8));
        socket.setSoTimeout(5000);
        java.io.InputStream in = socket.getInputStream();
        byte[] buf = new byte[4096];
        while (body.size() < length) {
            int n = in.read(buf, 0, Math.min(buf.length, length - body.size()));
            if (n < 0) break;
            body.write(buf, 0, n);
        }
        // An event pull waits up to a minute for news before it answers
        socket.setSoTimeout((int) camera.pullWaitMs() + 15_000);
        onvifScheme.set(socket instanceof javax.net.ssl.SSLSocket ? "https" : "http");
        onvifClient.set(socket.getInetAddress() != null ? socket.getInetAddress().getHostAddress() : "?");
        com.miroir.core.OnvifCamera.Response r;
        try {
            r = camera.handle(path, new String(body.toByteArray(), StandardCharsets.UTF_8), headers, headers.get("host"),
                AuthLimiter.keyFor(socket.getInetAddress()), onvifDevice);
        } finally {
            onvifScheme.remove();
            onvifClient.remove();
        }
        byte[] out = r.body.getBytes(StandardCharsets.UTF_8);
        String status = r.status == 200 ? "200 OK" : r.status == 400 ? "400 Bad Request" : "500 Internal Server Error";
        OutputStream os = socket.getOutputStream();
        os.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + com.miroir.core.OnvifCamera.CONTENT_TYPE + "\r\nContent-Length: " + out.length
            + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        os.write(out);
        os.flush();
        socket.close();
    }

    /** The same PIN or login as the web page. A PIN goes as the password, with any name. */
    static com.miroir.core.Login rtspLogin() {
        switch (authMode.get()) {
            case PIN:   return new com.miroir.core.Login(null, requiredPin.get(), true);
            case BASIC: return new com.miroir.core.Login(basicUser.get(), basicPass.get(), false);
            default:    return null;
        }
    }

    /** The newest JPEG, or a new one made for this request: with nobody watching, none is kept. */
    private byte[] mjpegSnapshot() throws InterruptedException {
        synchronized (frameLock) {
            com.miroir.core.JpegFrames.Frame frame = latestFrame.get();
            if (frame != null) return frame.copy();
        }
        snapshotWaiters.incrementAndGet();
        try {
            Handler h = imageHandler;
            if (h != null) {
                h.post(this::syncCapture);
                h.post(this::encodePendingOrRequestFrame);
            }
            com.miroir.core.JpegFrames.Frame frame = awaitFrame(-1, 2000);
            if (frame == null) return null;
            try {
                return frame.copy();
            } finally {
                frame.release();
            }
        } finally {
            snapshotWaiters.decrementAndGet();
            wakeCapture();
        }
    }

    /** A keyframe decoded into a JPEG. Paused or with the screen off, the card MJPEG viewers would see. */
    private byte[] h264Snapshot() throws InterruptedException {
        if (paused.get()) return renderCard(capWidth, capHeight, getString(R.string.paused_title), getString(R.string.paused_subtitle), true);
        if (blank()) return renderCard(capWidth, capHeight, getString(R.string.screen_off_title), getString(R.string.screen_off_subtitle), false);
        synchronized (snapshotLock) {
            long now = android.os.SystemClock.uptimeMillis();
            if (snapshotJpeg != null && now - snapshotAt < 500) return snapshotJpeg;
            // The encoder rests while nobody watches: wake it for this picture
            snapshotWaiters.incrementAndGet();
            try {
                wakeCapture();
                return h264SnapshotNow();
            } finally {
                snapshotWaiters.decrementAndGet();
                wakeCapture();
            }
        }
    }

    /** Holds snapshotLock. */
    private byte[] h264SnapshotNow() throws InterruptedException {
        com.miroir.core.VideoCodec.Encoder s = h264;
        for (int i = 0; i < 40 && s == null && running && sessionH264; i++) {
            Thread.sleep(50);
            s = h264;
        }
        if (s == null) return null;
        if (s.sps() == null) {
            // A fully static screen never draws a frame, so the encoder has nothing to start from
            Handler h = imageHandler;
            if (h != null) h.post(this::requestH264Frame);
        }
        // Drawn by the compositor, a still picture reaches the encoder only when it draws again
        // A woken encoder answers a keyframe request with the frame it had: give the redraw time
        // to reach it, then take only a keyframe made after it
        Compositor c = compositor;
        byte[] key;
        if (c != null) {
            c.redraw();
            Thread.sleep(250);
            s.requestKeyframe();
            c.redraw();
            key = s.awaitKeyframe(0, 1500);
        } else {
            key = s.awaitKeyframe(1000, 1000);
        }
        if (key == null) {
            // A still screen may send the encoder nothing, and a keyframe needs a frame to be
            Handler h = imageHandler;
            if (h != null) h.post(this::requestH264Frame);
            key = s.awaitKeyframe(1000, 2500);
        }
        com.miroir.core.CodecConfig config = s.config();
        if (key == null || config == null) return null;
        try {
            byte[] jpeg = SnapshotDecoder.toJpeg(config, key, s.width(), s.height(), quality());
            if (jpeg != null) {
                snapshotJpeg = jpeg;
                snapshotAt = android.os.SystemClock.uptimeMillis();
            }
            return jpeg;
        } catch (IOException e) {
            ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE, "Snapshot not decoded: " + e.getMessage());
            return null;
        }
    }

    /**
     * Blocks until a frame newer than {@code lastSent} is available, or returns the current frame
     * again after {@code timeoutMs} as a keepalive (null if none yet). The frame comes acquired:
     * the caller releases it once written.
     */
    private com.miroir.core.JpegFrames.Frame awaitFrame(long lastSent, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        synchronized (frameLock) {
            com.miroir.core.JpegFrames.Frame frame = latestFrame.get();
            while (running && (frame == null || frame.seq == lastSent)) {
                long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (left <= 0) break;
                frameLock.wait(left);
                frame = latestFrame.get();
            }
            if (frame != null) frame.acquire();
            return frame;
        }
    }

    /** H.264 for the viewer page: fMP4 for its MediaSource, or {@code raw} records for its own decoder. */
    /**
     * The running H.264 encoder once it settled on its format, waking it if it rests; else answers
     * the error itself and returns null.
     */
    private com.miroir.core.VideoCodec.Encoder awaitH264(Socket socket) throws IOException, InterruptedException {
        com.miroir.core.VideoCodec.Encoder s = h264;
        // There's none for a moment while a rotation or a new setting replaces the encoder
        for (int i = 0; i < 40 && s == null && running && sessionH264; i++) {
            Thread.sleep(50);
            s = h264;
        }
        if (!running || s == null) { sendHttpError(socket, 503, "H.264 mode is off"); return null; }
        // Resting with nobody watching: wake it now, the header needs a first frame
        if (s.suspended()) {
            Handler h = imageHandler;
            if (h != null) h.post(this::requestH264Frame);
        }
        if (!s.awaitFormat(500)) {
            // A fully static screen never draws a frame, so the encoder has nothing to start from
            Handler h = imageHandler;
            if (h != null) h.post(this::requestH264Frame);
            if (!s.awaitFormat(3000)) { sendHttpError(socket, 503, "Encoder not ready"); return null; }
        }
        return s;
    }

    /** The viewer page and its events, or 404 in a build without browsers. */
    private void servePage(String path, Socket socket, Map<String, String> headers, String query) throws IOException {
        com.miroir.core.Browsers b = browsers;
        if (b == null) { sendHttpError(socket, 404, "Not Found"); return; }
        b.serve(path, socket, headers, query);
    }

    /** The picture encoder's codec this stream ("h264", "h265"). */
    private static String sessionEncoder() {
        com.miroir.core.VideoCodec c = h264Codec();
        return c != null ? c.id() : CODEC_H264;
    }

    /** A format serves {@code path}: it keeps the connection. False when no format has it. */
    private boolean serveFormat(String path, Socket socket, Map<String, String> headers, String query) throws IOException {
        for (com.miroir.core.Format f : formats) {
            if (f.paths().contains(path)) {
                // A picture format that can't carry this stream's codec (HLS, TS in H.265) says so
                java.util.List<String> carries = f.carries(path);
                String codec = sessionH264 ? sessionEncoder() : null;
                if (codec != null && !carries.contains(codec) && carries.contains(CODEC_H264)) {
                    sendHttpError(socket, 415, "This stream is in " + codecName(codec) + "; this format takes H.264 only");
                    return true;
                }
                if (!"/stream".equals(path)) {
                    f.serve(path, socket, headers, query);
                    return true;
                }
                fit.opened(socket, queryValue(query, "view"));
                refit();
                try {
                    f.serve(path, socket, headers, query);
                } finally {
                    fit.closed(socket);
                    refit();
                }
                return true;
            }
        }
        return false;
    }

    /** The raw H.264 records for browsers that decode them themselves (WebCodecs). */
    /**
     * The heartbeat, with what the page's Diagnostics draw: frames, data, what auto quality uses.
     * The phone's own state (battery, heat, Wi-Fi) only when it's shared in the settings.
     */
    /** The frame rate aimed at for the page, "0.2" below one a second, else the whole {@code fps}. */
    private static String targetText(int fps) {
        long ms = frameMs();
        return ms > 1000 ? String.format(Locale.ROOT, "%.2f", 1000.0 / ms) : String.valueOf(fps);
    }

    private String pingJson(float fps, long kbps, long bytesPerFrame, Socket socket, String you) {
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT,
            "{\"type\":\"ping\",\"fps\":%.1f,\"viewers\":%d,\"target\":%s,\"kbps\":%d,\"frameBytes\":%d,"
                + "\"auto\":%b,\"quality\":%d,\"setQuality\":%d,\"percent\":%d,\"setPercent\":%d,\"setFps\":%s,"
                + "\"busy\":%d,\"locks\":%d,\"fitted\":%b",
            fps, viewerCount(), targetText(fps()), kbps, bytesPerFrame, autoQuality.get(), quality(), jpegQuality.get(),
            sizePx ? -1 : percentNow(), sizePx ? -1 : sizePercent, targetText(targetFps.get()), Math.round(lastLoad * 100),
            autoLocks | forcedLocks(sizePx, sessionH264, slowFrameMs.get() > 0), fitOn() && fitPercent < sizePercent));
        // The app's title in front, with its switch on and remote control allowed; never during the privacy pause
        String app = frontApp && controlRights != RemoteControl.Rights.NONE && !paused.get() ? (remoteControl() != null ? remoteControl().frontApp(this) : null) : "";
        if (!app.isEmpty()) b.append(",\"app\":").append(org.json.JSONObject.quote(app));
        if (shareDiagnostics) {
            com.miroir.core.Health health = com.miroir.core.Modules.first(com.miroir.core.Health.class);
            if (health != null) b.append(",\"phone\":").append(health.json(this, socket));
            b.append(",\"watching\":").append(watchingJson(you));
        }
        return b.append('}').toString();
    }

    /** Who is watching, for the page's Diagnostics. {@code you} is the address of the page asking. */
    private String watchingJson(String you) {
        org.json.JSONArray list = new org.json.JSONArray();
        String controller = control.controllerName();
        for (Viewers.Entry e : Viewers.list()) {
            try {
                list.put(new org.json.JSONObject()
                    .put("device", e.device).put("address", e.address).put("via", e.via == null ? org.json.JSONObject.NULL : e.via)
                    .put("format", e.format).put("secs", e.seconds())
                    .put("control", e.address.equals(controller)).put("you", e.address.equals(you)));
            } catch (org.json.JSONException ignored) {
                // Only strings and numbers go in
            }
        }
        return list.toString();
    }

    private void drainUntilClosed(Socket socket) {
        try {
            byte[] buf = new byte[256];
            while (socket.getInputStream().read(buf) != -1) { }
        } catch (Exception ignored) {}
    }

    /** An event for every viewer page open. Any thread may call it. */
    private void pushSseEvent(String json) {
        com.miroir.core.Browsers b = browsers;
        if (b != null) b.push(json);
    }


    /** The last page rendered, as is and gzipped: the same PIN and language give the same bytes. */
    private volatile Object[] pageCache;

    /** The viewer page, as is or gzipped. */
    private byte[] pageBytes(String languageChoice, boolean gzip) throws IOException {
        String pinForClient = (authMode.get() == AuthMode.PIN) ? requiredPin.get() : "";
        String key = viewerPage().key(pinForClient, languageChoice);
        Object[] cached = pageCache;
        if (cached == null || !key.equals(cached[0])) {
            byte[] raw = buildViewerHtml(pinForClient, languageChoice).getBytes(StandardCharsets.UTF_8);
            pageCache = cached = new Object[]{key, raw, gzip(raw)};
        }
        return (byte[]) cached[gzip ? 2 : 1];
    }

    static byte[] gzip(byte[] raw) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(raw.length / 3);
        try (java.util.zip.GZIPOutputStream z = new java.util.zip.GZIPOutputStream(out) {
            { def.setLevel(java.util.zip.Deflater.BEST_COMPRESSION); }
        }) {
            z.write(raw);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static void sendPage(Socket socket, String status, String extraHeaders, byte[] body) throws IOException {
        // The language can come from a cookie, and the page can carry the PIN: never cache it
        byte[] head = ("HTTP/1.1 " + status + "\r\nContent-Type: text/html; charset=utf-8\r\n" + extraHeaders
            + "Cache-Control: no-store\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8);
        // One write, so headers and page leave together instead of a small packet first
        byte[] all = new byte[head.length + body.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(body, 0, all, head.length, body.length);
        OutputStream os = socket.getOutputStream();
        os.write(all);
        os.flush();
        socket.close();
    }

    String buildViewerHtml(String pin, String languageChoice) throws IOException {
        return viewerPage().render(pin, languageChoice);
    }

    private ViewerPage viewerPage() {
        ViewerPage page = viewerPage;
        if (page == null) viewerPage = page = new ViewerPage(this);
        return page;
    }

    /** A language picked on the page: ?lang= in the address, else the cookie it set. */
    static String languageChoice(String query, Map<String, String> headers) {
        String lang = extractQueryParam(query, "lang");
        return lang != null ? lang : ViewerPage.cookie(headers.get("cookie"), ViewerPage.COOKIE);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
            getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(
                CONTROL_CHANNEL_ID, getString(R.string.control_channel), NotificationManager.IMPORTANCE_HIGH));
        }
    }

    private Notification buildNotification(int port) {
        PendingIntent stopPi = PendingIntent.getService(this, 0,
            new Intent(this, MiroirService.class).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pausePi = PendingIntent.getService(this, 1,
            new Intent(this, MiroirService.class).setAction(paused.get() ? ACTION_RESUME : ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        // Bring the existing activity forward instead of stacking a second one on it
        PendingIntent mainPi = PendingIntent.getActivity(this, 0,
            new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String controller = control.controllerName();
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(paused.get() ? R.string.notif_title_paused : R.string.notif_title))
            .setContentText(controller != null ? getString(R.string.notif_control, controller)
                : getString(R.string.notif_text, port, viewerText(getResources(), viewerCount())))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(mainPi)
            // In the app's order: Stop, Pause, then the light
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.stop), stopPi)
            .addAction(paused.get() ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause,
                getString(paused.get() ? R.string.resume : R.string.pause), pausePi)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true);
        if (controller != null) {
            b.addAction(0, getString(R.string.stop_control), PendingIntent.getService(this, 3,
                new Intent(this, MiroirService.class).setAction(ACTION_CONTROL_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }
        // After Stop control: a notification shows three actions, and that one matters more
        if (lightOffered) {
            b.addAction(0, getString(lightOn ? R.string.light_off : R.string.light_on), PendingIntent.getService(this, 4,
                new Intent(this, MiroirService.class).setAction(ACTION_LIGHT),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }
        return b.build();
    }

    static String viewerText(android.content.res.Resources res, int n) {
        return n == 0 ? res.getString(R.string.no_viewers) : res.getQuantityString(R.plurals.viewers, n, n);
    }

    /** Refreshes the viewer count; skipped once stopped so it can't bring back a dismissed notification. */
    private void updateNotification() {
        if (!running) return;
        // Never let a failed notification update take a viewer's stream down with it
        try {
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, buildNotification(savedPort));
            int count = viewerCount();
            if (count != shownViewers) {
                shownViewers = count;
                sendBroadcast(new Intent(ACTION_VIEWERS_CHANGED).setPackage(getPackageName()));
            }
        } catch (RuntimeException e) {
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Notification update failed: " + e.getMessage());
        }
    }

    /**
     * Counters for scripts/perf-test.sh: {@code adb shell dumpsys activity service <package>/com.miroir.MiroirService}.
     * Only adb (with the DUMP permission) can ask; nothing of it goes over the network.
     */
    @Override
    protected void dump(java.io.FileDescriptor fd, java.io.PrintWriter w, String[] args) {
        Runtime rt = Runtime.getRuntime();
        w.println("perf.running=" + running);
        w.println("perf.paused=" + paused.get());
        w.println("perf.viewers=" + viewerCount());
        w.println("perf.captured=" + perfCaptured.get());
        w.println("perf.encoded=" + framesEncoded.get());
        w.println("perf.encode_ns=" + encodeNanos.get());
        w.println("perf.codec_frames=" + perfCodecFrames.get());
        w.println("perf.bytes_sent=" + bytesSent.get());
        w.println("perf.accepted=" + perfAccepted.get());
        w.println("perf.audio_reads=" + perfAudioReads.get());
        w.println("perf.hung_up=" + perfHungUp.get());
        w.println("perf.sse_dropped=" + (browsers != null ? browsers.dropped() : 0));
        w.println("perf.refused=" + perfRefused.get());
        for (Map.Entry<String, AtomicLong> e : perfRequests.entrySet()) {
            w.println("perf.req_" + e.getKey() + "=" + e.getValue().get());
        }
        w.println("perf.threads=" + Thread.activeCount());
        w.println("perf.heap_used=" + (rt.totalMemory() - rt.freeMemory()));
        for (String stat : new String[]{"art.gc.gc-count", "art.gc.gc-time", "art.gc.bytes-allocated",
                "art.gc.blocking-gc-count"}) {
            w.println("perf." + stat.substring(7).replace('-', '_') + "=" + android.os.Debug.getRuntimeStat(stat));
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        liveControl = null;
        if (live == this) live = null;
        stopCapture();
        for (com.miroir.core.Module m : com.miroir.core.Modules.all()) m.detach();
        RemoteControl remote = remoteControl();
        if (remote != null) remote.releaseWireless(this);
        control.shutdown();
        try { if (serverSocket != null) serverSocket.close(); } catch (IOException ignored) {}
        if (serverThread    != null) serverThread.interrupt();
        if (ticker     != null) ticker.shutdownNow();
        if (rebuildExecutor != null) rebuildExecutor.shutdownNow();
        if (captureExecutor != null) captureExecutor.shutdownNow();
        httpPool.shutdownNow();
    }
}
