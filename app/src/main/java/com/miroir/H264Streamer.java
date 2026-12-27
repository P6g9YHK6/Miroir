package com.miroir;

import com.miroir.core.FanOut;
import com.miroir.core.Fmp4Muxer;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.util.List;

/**
 * Hardware H.264 encoding of the virtual display. The display renders straight into the
 * encoder's input surface; each encoded frame becomes an fMP4 fragment and a raw record, each
 * for its own {@link FanOut}.
 */
final class H264Streamer {

    interface FrameSink {
        /** An fMP4 fragment, one frame late (see {@link #drain}). */
        void onFragment(byte[] fragment, boolean keyframe);
        /** The same frame as a {@link #rawRecord}, as soon as it's encoded. */
        void onRaw(byte[] record, boolean keyframe);
        /** Every frame, as soon as it's encoded, whether anyone gets it or not. */
        default void onEncoded(int bytes, boolean keyframe) {}
        /** Nobody would get them: they aren't built. */
        default boolean wantsFragments() { return true; }
        default boolean wantsRaw() { return true; }
    }

    private static final long REPEAT_US = 100_000;
    static final int RAW_HEADER = 13;

    private final int width, height, fps, bitrate;
    // The H.264 profile asked for (H264Profiles), auto for the phone's own
    private volatile String profile = H264Profiles.AUTO;
    private final FrameSink sink;
    private final Object initLock = new Object();
    private MediaCodec codec;
    private Surface surface;
    private Thread drainThread;
    private volatile boolean running;
    private volatile Fmp4Muxer muxer;
    private volatile byte[] initSegment;
    private volatile byte[] parameterSets;
    private volatile byte[] sps, pps;
    // The newest keyframe with its SPS and PPS in front, for a snapshot to decode
    private final Object keyLock = new Object();
    private byte[] lastKeyframe;
    private long lastKeyAt;
    private volatile long lastFrameAt;

    /** When the encoder last gave a frame, in uptime ms. */
    long lastFrameAt() { return lastFrameAt; }

    H264Streamer(int width, int height, int fps, int bitrate, FrameSink sink) {
        this.width = width;
        this.height = height;
        this.fps = fps;
        this.bitrate = bitrate;
        this.sink = sink;
    }

    /** Bits per second for a quality setting of 10 to 100: about 0.02 to 0.1 bits per pixel per frame. */
    static int bitrateFor(int width, int height, int fps, int quality) {
        double bpp = 0.02 + (Math.max(10, Math.min(100, quality)) - 10) / 90.0 * 0.08;
        long bps = Math.round((double) width * height * fps * bpp);
        return (int) Math.max(500_000, Math.min(20_000_000, bps));
    }

    /** The encoder's format, with the profile asked for at {@code level}, or the phone's own when 0. */
    private MediaFormat format(String asked, int level) {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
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
        if (level > 0) {
            f.setInteger(MediaFormat.KEY_PROFILE, H264Profiles.codecProfile(asked));
            f.setInteger(MediaFormat.KEY_LEVEL, level);
        }
        return f;
    }

    /** Starts the encoder and returns the surface the virtual display should draw into. */
    Surface start() throws Exception {
        String asked = profile;
        int level = H264Profiles.askLevel(H264Profiles.encoderLevels(), asked);
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        try {
            codec.configure(format(asked, level), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        } catch (RuntimeException e) {
            if (level == 0) throw e;
            // Listed but refused: the phone's own profile rather than no stream
            ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE,
                "The encoder refused the " + asked + " profile, using its own: " + e.getMessage());
            codec.release();
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            codec.configure(format(asked, 0), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }
        surface = codec.createInputSurface();
        codec.start();
        running = true;
        drainThread = new Thread(this::drain, "H264Drain");
        drainThread.setDaemon(true);
        drainThread.start();
        return surface;
    }

    Surface surface() { return surface; }

    int width()  { return width; }
    int height() { return height; }
    int fps()    { return fps; }
    int bitrate() { return bitrate; }
    /** Before start(): the profile to ask for, from H264Profiles. */
    void setProfile(String p) { profile = p != null ? p : H264Profiles.AUTO; }
    /** The profile the encoder makes, from its SPS, or null before it settled or if it's another. */
    String profileNow() { return H264Profiles.ofSps(sps); }
    /** The parameter sets without start codes, or null before the encoder settled on its format. */
    byte[] sps() { return sps; }
    byte[] pps() { return pps; }

    /**
     * A keyframe (Annex B, SPS and PPS first) at most {@code maxAgeMs} old, asking the encoder for a
     * new one if needed and waiting up to {@code timeoutMs}. Null if none came.
     */
    byte[] awaitKeyframe(long maxAgeMs, long timeoutMs) throws InterruptedException {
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

    /** The init segment, waiting up to {@code timeoutMs} for the encoder to produce it. */
    byte[] awaitInitSegment(long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (initLock) {
            while (initSegment == null && running) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                initLock.wait(left);
            }
            return initSegment;
        }
    }

    /** The init segment with a sound track beside the picture, or null before the encoder has one. */
    byte[] initSegment(Fmp4Muxer.Sound sound) {
        Fmp4Muxer m = muxer;
        return m != null ? m.initSegment(sound) : null;
    }

    String codecString() {
        Fmp4Muxer m = muxer;
        return m != null ? m.codecString() : "avc1.42e01f";
    }

    /** Takes effect at once, without restarting the encoder. */
    void setBitrate(int bps) { setParameter(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps); }

    void requestKeyframe() { setParameter(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0); }

    private volatile boolean suspended;

    /**
     * Suspended, the encoder takes no pictures and repeats none: with nobody watching it would
     * otherwise send its last frame again every {@link #REPEAT_US}. A keyframe comes on waking.
     */
    void setSuspended(boolean on) {
        if (suspended == on) return;
        suspended = on;
        setParameter(MediaCodec.PARAMETER_KEY_SUSPEND, on ? 1 : 0);
        if (!on) {
            // The frame held from before the rest would reach the next viewer as one picture
            // lasting the whole rest, before anything live: it goes, the keyframe asked for replaces it
            dropHeld = true;
            requestKeyframe();
        }
    }

    private volatile boolean dropHeld;

    boolean suspended() { return suspended; }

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
     * Each frame is held until the next one arrives, so its fragment can carry its real
     * duration: frames come irregularly (a static screen only sends repeats), and with a fixed
     * duration the browser's timeline gets holes it stalls at. Costs at most one frame, or
     * REPEAT_US on a static screen.
     */
    private void drain() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        FrameDelay delay = new FrameDelay();
        // Two buffers in turn: the delay holds one frame while the next is read into the other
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
                Fmp4Muxer m = muxer;
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && m != null) {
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
                            sink.onRaw(rawRecord(key ? parameterSets : null, frame, size, info.presentationTimeUs, key), key);
                        }
                        if (dropHeld) {
                            dropHeld = false;
                            delay.clear();
                        }
                        delay.offer(frame, size, info.presentationTimeUs, key, (f, length, ptsUs, durationUs, k) -> {
                            if (sink.wantsFragments()) sink.onFragment(m.fragment(f, 0, length, ptsUs, durationUs, k), k);
                        });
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

    /**
     * One frame for a viewer that decodes by itself: u32 size of the data, u8 flags (1 for a
     * keyframe), u64 timestamp in microseconds, then the data with start codes. Keyframes get
     * {@code parameterSets} (SPS and PPS) in front unless the encoder already put them there.
     */
    static byte[] rawRecord(byte[] parameterSets, byte[] frame, long ptsUs, boolean key) {
        return rawRecord(parameterSets, frame, frame.length, ptsUs, key);
    }

    /** The first {@code length} bytes of {@code frame}. */
    static byte[] rawRecord(byte[] parameterSets, byte[] frame, int length, long ptsUs, boolean key) {
        byte[] prefix = parameterSets != null && !startsWithSps(frame, length) ? parameterSets : new byte[0];
        return ByteBuffer.allocate(RAW_HEADER + prefix.length + length)
            .putInt(prefix.length + length).put((byte) (key ? 1 : 0)).putLong(ptsUs)
            .put(prefix).put(frame, 0, length).array();
    }

    private static boolean startsWithSps(byte[] frame, int length) {
        int i = 0;
        while (i < length && frame[i] == 0) i++;
        return i + 1 < length && frame[i] == 1 && (frame[i + 1] & 0x1f) == 7;
    }

    static byte[] withStartCodes(byte[]... nals) {
        int size = 0;
        for (byte[] n : nals) size += 4 + n.length;
        ByteBuffer b = ByteBuffer.allocate(size);
        for (byte[] n : nals) b.putInt(1).put(n);
        return b.array();
    }

    /** Holds each frame until the next one arrives, then emits it with the real gap as its duration. */
    static final class FrameDelay {
        /** {@code frame} holds {@code length} bytes, and only until emit returns. */
        interface Out { void emit(byte[] frame, int length, long ptsUs, long durationUs, boolean key); }

        private byte[] held;
        private int heldLength;
        private long heldPts;
        private boolean heldKey;

        /** Keeps {@code frame}, unchanged, until the next offer: the caller mustn't write into it before. */
        void offer(byte[] frame, int length, long ptsUs, boolean key, Out out) {
            // 1 ms floor: a zero duration would make the browser drop the frame
            if (held != null) out.emit(held, heldLength, heldPts, Math.max(1000, ptsUs - heldPts), heldKey);
            held = frame;
            heldLength = length;
            heldPts = ptsUs;
            heldKey = key;
        }

        /** Forgets the held frame without emitting it. */
        void clear() { held = null; }
    }

    /** SPS and PPS arrive as csd-0 and csd-1 once the encoder has settled on its format. */
    private void onFormat(MediaFormat format) {
        byte[] sps = firstNal(format.getByteBuffer("csd-0"));
        byte[] pps = firstNal(format.getByteBuffer("csd-1"));
        if (sps == null || pps == null || sps.length < 4) {
            ErrorReporter.get().error(ErrorReporter.Source.IMAGE_ENCODE, "H.264 encoder gave no SPS/PPS");
            return;
        }
        this.sps = sps;
        this.pps = pps;
        String made = H264Profiles.ofSps(sps), asked = profile;
        if (!H264Profiles.AUTO.equals(asked) && !asked.equals(made))
            ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE,
                "Asked for the " + asked + " profile, the encoder makes " + (made != null ? made : "profile " + (sps[1] & 0xff)));
        parameterSets = withStartCodes(sps, pps);
        Fmp4Muxer m = new Fmp4Muxer(sps, pps, width, height);
        muxer = m;
        synchronized (initLock) {
            initSegment = m.initSegment();
            initLock.notifyAll();
        }
    }

    private static byte[] firstNal(ByteBuffer b) {
        if (b == null) return null;
        byte[] raw = new byte[b.remaining()];
        b.duplicate().get(raw);
        List<byte[]> nals = Fmp4Muxer.nalUnits(raw, 0, raw.length);
        return nals.isEmpty() ? raw : nals.get(0);
    }

    void stop() {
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
