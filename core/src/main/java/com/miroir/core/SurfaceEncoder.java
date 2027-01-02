package com.miroir.core;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.view.Surface;

import java.nio.ByteBuffer;

/**
 * Hardware encoding of the virtual display, for any codec MediaCodec has (H.264 built in, H.265
 * from its plugin). The display renders straight into the encoder's input surface; each encoded
 * frame goes to the formats as is, and as a raw record. A codec says how it's configured and
 * reads its parameter sets ({@link #configure}, {@link #parse}); the rest is shared.
 */
public abstract class SurfaceEncoder implements VideoCodec.Encoder {

    protected static final long REPEAT_US = 100_000;

    protected final int width, height, fps, bitrate;
    private final String mime, thread;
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

    /** {@code mime}: MediaFormat's, such as video/avc; {@code thread}: its drain thread's name. */
    protected SurfaceEncoder(String mime, String thread, int width, int height, int fps, int bitrate, VideoCodec.Sink sink) {
        this.mime = mime;
        this.thread = thread;
        this.width = width;
        this.height = height;
        this.fps = fps;
        this.bitrate = bitrate;
        this.sink = sink;
    }

    /** The encoder's format, as every codec has it: its size, bitrate and frame rate, realtime, repeats. */
    protected MediaFormat format() {
        MediaFormat f = MediaFormat.createVideoFormat(mime, width, height);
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
            // No frame may wait for a later one: B-frames add their delay, and the MP4, RTP and
            // WebCodecs paths expect frames in the order they're shown
            f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) f.setInteger(MediaFormat.KEY_LATENCY, 1);
        return f;
    }

    /**
     * Configures {@code c} with {@code f}, or, if the encoder refuses, without the low-delay hints
     * of {@link #format()}: an encoder that doesn't know them must still stream.
     */
    protected static void configure(MediaCodec c, MediaFormat f) {
        try {
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        } catch (RuntimeException e) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                || !f.containsKey(MediaFormat.KEY_MAX_B_FRAMES) && !f.containsKey(MediaFormat.KEY_LATENCY)) throw e;
            f.removeKey(MediaFormat.KEY_MAX_B_FRAMES);
            f.removeKey(MediaFormat.KEY_LATENCY);
            ErrorReporter.get().info(ErrorReporter.Source.IMAGE_ENCODE, "The encoder refused the low-delay settings: " + e.getMessage());
            c.reset();
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }
    }

    /** A new encoder of this codec, configured; the codec's own settings (a profile) are its to add. */
    protected MediaCodec configure() throws Exception {
        MediaCodec c = MediaCodec.createEncoderByType(mime);
        try {
            configure(c, format());
        } catch (RuntimeException e) {
            c.release();
            throw e;
        }
        return c;
    }

    /** The parameter sets out of the encoder's settled format (csd-0...), or null when they're missing. */
    protected abstract CodecConfig parse(MediaFormat format);

    /** Its name in messages: "H.264". */
    protected abstract String name();

    /** What's said when the settled format has no parameter sets. */
    protected String noSets() { return name() + " encoder gave no parameter sets"; }

    /** Before the encoder settled: the codec string players are given. */
    protected abstract String defaultCodecString();

    /** Once settled, before the formats hear of it: a codec may say what it got (its profile). */
    protected void settled(CodecConfig c) {}

    /** Starts the encoder and returns the surface the virtual display should draw into. */
    @Override public Surface start() throws Exception {
        MediaCodec c = configure();
        Surface in = null;
        try {
            in = c.createInputSurface();
            c.start();
        } catch (RuntimeException e) {
            if (in != null) in.release();
            c.release();
            throw e;
        }
        codec = c;
        surface = in;
        running = true;
        drainThread = new Thread(this::drain, thread);
        drainThread.setDaemon(true);
        drainThread.start();
        return surface;
    }

    @Override public Surface surface() { return surface; }

    @Override public int width()  { return width; }
    @Override public int height() { return height; }
    @Override public int fps()    { return fps; }
    protected int bitrate() { return bitrate; }
    /** The profile it makes, or null: H.264's say */
    @Override public String profileNow() { return null; }
    /** The SPS and PPS without start codes (H.265: its SPS and PPS), or null before the encoder settled. */
    @Override public byte[] sps() { CodecConfig c = config; return c == null ? null : c.isH265() ? c.get(1) : c.get(0); }
    @Override public byte[] pps() { CodecConfig c = config; return c == null ? null : c.isH265() ? c.get(2) : c.get(1); }
    @Override public CodecConfig config() { return config; }

    /**
     * A keyframe (Annex B, its parameter sets first) at most {@code maxAgeMs} old, asking the encoder for a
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
        long deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs;
        synchronized (initLock) {
            while (config == null && running) {
                long left = deadline - android.os.SystemClock.elapsedRealtime();
                if (left <= 0) break;
                initLock.wait(left);
            }
            return config != null;
        }
    }

    /** The codec string players are given, from the SPS: profile, constraints and level. */
    @Override public String codecString() {
        CodecConfig c = config;
        byte[] sps = c == null ? null : c.isH265() ? c.get(1) : c.get(0);
        return sps != null && sps.length >= 4 ? c.codecString() : defaultCodecString();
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
    public static boolean fromBeforeRest(long ptsUs, long restFromUs, long restToUs, long sinceWakeMs) {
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
        // Its own reference: stop() nulls the field once it gave up waiting for this thread
        MediaCodec codec = this.codec;
        if (codec == null) return;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[][] frames = {new byte[64 * 1024], new byte[64 * 1024]};
        int turn = 0;
        while (running) {
            try {
                int idx = codec.dequeueOutputBuffer(info, 100_000);
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    onFormat(codec.getOutputFormat());
                    continue;
                }
                if (idx < 0) continue;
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
                            sink.onRaw(RawRecord.make(key ? parameterSets : null, frame, size, pts, key), key);
                        }
                        sink.onFrame(frame, size, pts, key);
                    }
                }
                codec.releaseOutputBuffer(idx, false);
            } catch (RuntimeException e) {
                // Stopped meanwhile is quiet; a codec or format failing ends the stream, not the app
                if (running) ErrorReporter.get().error(ErrorReporter.Source.IMAGE_ENCODE, name() + " drain stopped: " + e);
                break;
            }
        }
    }

    /** Kept as a copy: the frame's buffer is reused for later frames. */
    private void keepKeyframe(byte[] frame, int length) {
        byte[] ps = parameterSets;
        byte[] whole;
        if (ps != null && !RawRecord.startsWithSps(frame, length)) {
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

    /** The parameter sets arrive in the output format once the encoder has settled on it. */
    private void onFormat(MediaFormat format) {
        CodecConfig c = parse(format);
        if (c == null) {
            ErrorReporter.get().error(ErrorReporter.Source.IMAGE_ENCODE, noSets());
            return;
        }
        settled(c);
        config = c;
        parameterSets = c.annexB();
        sink.onConfig(c);
        synchronized (initLock) { initLock.notifyAll(); }
    }

    /** The distinct NAL units of {@code b} without start codes (several PPS in csd-1), empty if none. */
    protected static java.util.List<byte[]> allNals(ByteBuffer b) {
        java.util.List<byte[]> out = new java.util.ArrayList<>();
        if (b == null) return out;
        byte[] raw = new byte[b.remaining()];
        b.duplicate().get(raw);
        java.util.List<byte[]> nals = Nals.units(raw, 0, raw.length);
        if (nals.isEmpty() && raw.length > 0) nals = java.util.Collections.singletonList(raw);
        for (byte[] n : nals) {
            boolean seen = false;
            for (byte[] o : out) seen |= java.util.Arrays.equals(o, n);
            if (!seen && n.length > 0) out.add(n);
        }
        return out;
    }

    /** The first NAL unit of {@code b} without its start code (csd-0, csd-1), or null. */
    protected static byte[] firstNal(ByteBuffer b) {
        if (b == null) return null;
        byte[] raw = new byte[b.remaining()];
        b.duplicate().get(raw);
        java.util.List<byte[]> nals = Nals.units(raw, 0, raw.length);
        return nals.isEmpty() ? raw : nals.get(0);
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
