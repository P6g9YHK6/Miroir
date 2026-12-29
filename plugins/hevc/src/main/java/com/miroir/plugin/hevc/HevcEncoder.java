package com.miroir.plugin.hevc;

import com.miroir.core.CodecConfig;
import com.miroir.core.ErrorReporter;
import com.miroir.core.Hevc;
import com.miroir.core.VideoCodec;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.view.Surface;

import java.nio.ByteBuffer;

/**
 * Hardware H.265 encoding of the virtual display, as the app's H.264 encoder does it: the display
 * renders into the encoder's surface; each frame goes to the formats as is, and as a raw record.
 */
final class HevcEncoder implements VideoCodec.Encoder {

    private static final long REPEAT_US = 100_000;
    static final int RAW_HEADER = com.miroir.core.RawRecord.HEADER;

    private final int width, height, fps, bitrate;
    private final VideoCodec.Sink sink;
    private final Object initLock = new Object();
    private MediaCodec codec;
    private Surface surface;
    private Thread drainThread;
    private volatile boolean running;
    private volatile byte[] parameterSets;
    private volatile CodecConfig config;
    // The newest keyframe with its SPS and PPS in front, for a snapshot to decode
    private final Object keyLock = new Object();
    private byte[] lastKeyframe;
    private long lastKeyAt;
    private volatile long lastFrameAt;

    /** When the encoder last gave a frame, in uptime ms. */
    @Override public long lastFrameAt() { return lastFrameAt; }

    HevcEncoder(int width, int height, int fps, int bitrate, VideoCodec.Sink sink) {
        this.width = width;
        this.height = height;
        this.fps = fps;
        this.bitrate = bitrate;
        this.sink = sink;
    }

    /** The encoder's format, its own profile. */
    private MediaFormat format() {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        // A static screen sends no new frames: repeat the last one, which also bounds how long
        // drain() holds a frame back waiting for the next one
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, REPEAT_US);
        f.setInteger(MediaFormat.KEY_PRIORITY, 0); // realtime
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps);
        }
        return f;
    }

    /** Starts the encoder and returns the surface the virtual display should draw into. */
    @Override public Surface start() throws Exception {
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC);
        try {
            codec.configure(format(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        } catch (RuntimeException e) {
            codec.release();
            codec = null;
            throw e;
        }
        surface = codec.createInputSurface();
        codec.start();
        running = true;
        drainThread = new Thread(this::drain, "HevcDrain");
        drainThread.setDaemon(true);
        drainThread.start();
        return surface;
    }

    @Override public Surface surface() { return surface; }

    @Override public int width()  { return width; }
    @Override public int height() { return height; }
    @Override public int fps()    { return fps; }
    /** H.264's profiles only */
    @Override public String profileNow() { return null; }
    /** The parameter sets without start codes, or null before the encoder settled on its format. */
    @Override public byte[] sps() { CodecConfig c = config; return c != null ? c.get(1) : null; }
    @Override public byte[] pps() { CodecConfig c = config; return c != null ? c.get(2) : null; }
    @Override public CodecConfig config() { return config; }

    /**
     * A keyframe (Annex B, VPS, SPS and PPS first) at most {@code maxAgeMs} old, asking the encoder for a
     * new one if needed and waiting up to {@code timeoutMs}. Null if none came.
     */
    @Override public byte[] awaitKeyframe(long maxAgeMs, long timeoutMs) throws InterruptedException {
        long now = android.os.SystemClock.uptimeMillis();
        synchronized (keyLock) {
            if (lastKeyframe != null && now - lastKeyAt <= maxAgeMs) return lastKeyframe;
        }
        requestKeyframe();
        long deadline = now + timeoutMs;
        synchronized (keyLock) {
            while (running && (lastKeyframe == null || lastKeyAt < now)) {
                long left = deadline - android.os.SystemClock.uptimeMillis();
                if (left <= 0) return null;
                keyLock.wait(left);
            }
            return lastKeyAt >= now ? lastKeyframe : null;
        }
    }

    /** Whether the encoder settled on its format, waiting up to {@code timeoutMs} for it. */
    @Override public boolean awaitFormat(long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (initLock) {
            while (config == null && running) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                initLock.wait(left);
            }
            return config != null;
        }
    }

    /** The codec string players are given, from the SPS: profile, tier, level and constraints. */
    @Override public String codecString() {
        CodecConfig c = config;
        return c != null ? c.codecString() : "hvc1.1.6.L93.B0";
    }

    /** Takes effect at once, without restarting the encoder. */
    @Override public void setBitrate(int bps) { setParameter(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps); }

    @Override public void requestKeyframe() { setParameter(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0); }

    private volatile boolean suspended;

    /**
     * Suspended, the encoder takes no pictures and repeats none: with nobody watching it would
     * otherwise send its last frame again every {@link #REPEAT_US}. A keyframe comes on waking.
     */
    @Override public void setSuspended(boolean on) {
        if (suspended == on) return;
        suspended = on;
        setParameter(MediaCodec.PARAMETER_KEY_SUSPEND, on ? 1 : 0);
        if (on) {
            restFromUs = System.nanoTime() / 1000;
        } else {
            restToUs = System.nanoTime() / 1000;
            staleAfterRest = 0;
            restEndedAt = android.os.SystemClock.uptimeMillis();
        }
        if (!on) {
            // A frame held from before the rest would reach the next viewer as one picture
            // lasting the whole rest, before anything live: it goes, the keyframe asked for replaces it
            sink.onResumed();
            requestKeyframe();
        }
    }

    @Override public boolean suspended() { return suspended; }

    /** The last rest, on the frames' clock, and when it ended. */
    private volatile long restFromUs, restToUs, restEndedAt;
    /** How many frames from before the last rest were given the time of waking, a millisecond apart. */
    private int staleAfterRest;

    /**
     * A frame the encoder made before the rest but gives out only after it: with its own time, the
     * first viewer would see it last the whole rest. Only just after waking, and only for times inside the
     * rest, so an encoder on another clock loses nothing.
     */
    static boolean fromBeforeRest(long ptsUs, long restFromUs, long restToUs, long sinceWakeMs) {
        return sinceWakeMs < 1000 && restToUs > restFromUs
            && ptsUs >= restFromUs - 2_000_000 && ptsUs < restToUs - 30_000;
    }

    private void setParameter(String key, int value) {
        MediaCodec c = codec;
        if (c == null || !running) return;
        try {
            Bundle b = new Bundle();
            b.putInt(key, value);
            c.setParameters(b);
        } catch (IllegalStateException ignored) {}
    }

    /**
     * Frames go out in the encoder's own buffers, two in turn: a format may hold one frame until
     * the next arrives (MP4 does, for its duration) while the next is read into the other.
     */
    private void drain() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[][] frames = {new byte[64 * 1024], new byte[64 * 1024]};
        int turn = 0;
        while (running) {
            int idx;
            try {
                idx = codec.dequeueOutputBuffer(info, 100_000);
            } catch (IllegalStateException e) {
                break;
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                onFormat(codec.getOutputFormat());
                continue;
            }
            if (idx < 0) continue;
            try {
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && config != null) {
                    // Made before the rest, it's given the time of waking: it may be the keyframe a
                    // new viewer needs, so it stays, but it doesn't last the whole rest
                    long pts = info.presentationTimeUs;
                    if (fromBeforeRest(pts, restFromUs, restToUs, android.os.SystemClock.uptimeMillis() - restEndedAt)) {
                        pts = restToUs + 1000L * staleAfterRest++;
                    }
                    ByteBuffer buf = codec.getOutputBuffer(idx);
                    if (buf != null) {
                        int size = info.size;
                        if (frames[turn].length < size) frames[turn] = new byte[size + size / 4];
                        byte[] frame = frames[turn];
                        turn ^= 1;
                        buf.position(info.offset);
                        buf.get(frame, 0, size);
                        lastFrameAt = android.os.SystemClock.uptimeMillis();
                        boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                        if (key) keepKeyframe(frame, size);
                        sink.onEncoded(size, key);
                        if (sink.wantsRaw()) {
                            sink.onRaw(rawRecord(key ? parameterSets : null, frame, size, pts, key), key);
                        }
                        sink.onFrame(frame, size, pts, key);
                    }
                }
                codec.releaseOutputBuffer(idx, false);
            } catch (IllegalStateException e) {
                break;
            }
        }
    }

    /** Kept as a copy: the frame's buffer is reused for later frames. */
    private void keepKeyframe(byte[] frame, int length) {
        byte[] ps = parameterSets;
        byte[] whole;
        if (ps != null && !startsWithSps(frame, length)) {
            whole = new byte[ps.length + length];
            System.arraycopy(ps, 0, whole, 0, ps.length);
            System.arraycopy(frame, 0, whole, ps.length, length);
        } else {
            whole = java.util.Arrays.copyOf(frame, length);
        }
        synchronized (keyLock) {
            lastKeyframe = whole;
            lastKeyAt = android.os.SystemClock.uptimeMillis();
            keyLock.notifyAll();
        }
    }

    private static byte[] rawRecord(byte[] parameterSets, byte[] frame, int length, long ptsUs, boolean key) {
        return com.miroir.core.RawRecord.make(parameterSets, frame, length, ptsUs, key);
    }

    /** Whether the frame starts with its VPS already. */
    private static boolean startsWithSps(byte[] frame, int length) {
        int i = 0;
        while (i < length && frame[i] == 0) i++;
        return i + 1 < length && frame[i] == 1 && Hevc.type(frame[i + 1]) == Hevc.VPS;
    }

    /** VPS, SPS and PPS arrive together as csd-0 once the encoder has settled on its format. */
    private void onFormat(MediaFormat format) {
        ByteBuffer b = format.getByteBuffer("csd-0");
        CodecConfig c = null;
        if (b != null) {
            byte[] raw = new byte[b.remaining()];
            b.duplicate().get(raw);
            c = Hevc.fromAnnexB(raw, 0, raw.length);
        }
        if (c == null) {
            ErrorReporter.get().error(ErrorReporter.Source.IMAGE_ENCODE, "H.265 encoder gave no VPS/SPS/PPS");
            return;
        }
        config = c;
        parameterSets = c.annexB();
        sink.onConfig(c);
        synchronized (initLock) { initLock.notifyAll(); }
    }

    @Override public void stop() {
        running = false;
        synchronized (initLock) { initLock.notifyAll(); }
        synchronized (keyLock) { keyLock.notifyAll(); }
        if (drainThread != null) {
            try { drainThread.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            drainThread = null;
        }
        if (codec != null) {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            codec = null;
        }
        if (surface != null) {
            surface.release();
            surface = null;
        }
    }
}
