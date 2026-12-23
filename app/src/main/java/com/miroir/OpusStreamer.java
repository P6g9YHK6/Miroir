package com.miroir;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;

import androidx.annotation.RequiresApi;

import java.nio.ByteBuffer;

/** Encodes captured 16-bit PCM to Opus and hands WebM clusters to a {@link FanOut}. */
@RequiresApi(api = Build.VERSION_CODES.Q)
final class OpusStreamer {

    static final int SAMPLE_RATE = 48000;

    private final int channels;
    private final FanOut out;
    // Bare packets for RTSP, each with its timestamp in front: see {@link #timed}
    private final FanOut packets;
    private final byte[] header;
    private MediaCodec codec;
    private Thread drainThread;
    private volatile boolean running;
    private boolean warnedFull;
    /**
     * When each queued buffer was recorded, and how many samples it holds. Encoders count their
     * output times on from the first buffer and miss the gaps, so the times are kept here.
     */
    private final java.util.ArrayDeque<long[]> queued = new java.util.ArrayDeque<>();
    /** Samples of the oldest queued buffer already in a packet. */
    private long usedOfHead;

    OpusStreamer(int channels, FanOut out) { this(channels, out, null); }

    OpusStreamer(int channels, FanOut out, FanOut packets) {
        this.channels = channels;
        this.out = out;
        this.packets = packets;
        this.header = WebmMuxer.header(channels, SAMPLE_RATE);
    }

    /** What every new viewer gets first. */
    byte[] header() { return header; }

    /** Throws if the device has no Opus encoder; the caller then serves PCM only. */
    void start() throws Exception {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE, channels);
        f.setInteger(MediaFormat.KEY_BIT_RATE, channels == 1 ? 64_000 : 96_000);
        f.setInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT);
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS);
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        codec.start();
        running = true;
        drainThread = new Thread(this::drain, "OpusDrain");
        drainThread.setDaemon(true);
        drainThread.start();
    }

    /**
     * Called from the audio capture thread with interleaved 16-bit samples, the first of them
     * recorded at {@code ptsUs} on the picture's clock (see {@link AudioClock}).
     */
    void feed(byte[] pcm, int length, long ptsUs) {
        MediaCodec c = codec;
        if (!running || c == null) return;
        int offset = 0;
        try {
            while (offset < length && running) {
                int idx = c.dequeueInputBuffer(10_000);
                if (idx < 0) {
                    // Encoder can't keep up: drop this read rather than stall capture
                    if (!warnedFull) {
                        warnedFull = true;
                        ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE, "Opus encoder busy, dropping audio");
                    }
                    return;
                }
                ByteBuffer in = c.getInputBuffer(idx);
                if (in == null) return;
                in.clear();
                int n = Math.min(in.remaining(), length - offset);
                n -= n % (2 * channels); // whole sample frames only
                long at = ptsUs + (long) (offset / (2 * channels)) * 1_000_000L / SAMPLE_RATE;
                if (n <= 0) {
                    c.queueInputBuffer(idx, 0, 0, at, 0); // hand the buffer back
                    return;
                }
                in.put(pcm, offset, n);
                synchronized (queued) { queued.add(new long[]{at, n / (2 * channels)}); }
                c.queueInputBuffer(idx, 0, n, at, 0);
                offset += n;
            }
        } catch (IllegalStateException e) {
            // stopped while feeding
        }
    }

    private void drain() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] packet = new byte[4000];
        while (running) {
            int idx;
            try {
                idx = codec.dequeueOutputBuffer(info, 100_000);
            } catch (IllegalStateException e) {
                break;
            }
            if (idx < 0) continue;
            try {
                // Config buffers carry the codec's own header; ours is built in WebmMuxer
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                    ByteBuffer buf = codec.getOutputBuffer(idx);
                    if (buf != null) {
                        if (packet.length < info.size) packet = new byte[info.size];
                        buf.position(info.offset);
                        buf.get(packet, 0, info.size);
                        long ptsUs = take(samples(packet[0]));
                        out.publish(WebmMuxer.cluster(ptsUs / 1000, packet, 0, info.size), true);
                        if (packets != null && packets.size() > 0) {
                            packets.publish(timed(ptsUs, packet, 0, info.size), true);
                        }
                    }
                }
                codec.releaseOutputBuffer(idx, false);
            } catch (IllegalStateException e) {
                break;
            }
        }
    }

    /** For tests: buffers as if queued, each {when, samples}. */
    void start(long[][] buffers) {
        synchronized (queued) { for (long[] b : buffers) queued.add(b.clone()); }
    }

    /** When the next {@code count} samples out of the encoder were recorded, and moves past them. */
    long take(int count) {
        synchronized (queued) {
            long[] head = queued.peek();
            if (head == null) return AudioClock.nowUs();
            long at = head[0] + usedOfHead * 1_000_000L / SAMPLE_RATE;
            usedOfHead += count;
            while (head != null && usedOfHead >= head[1]) {
                usedOfHead -= head[1];
                queued.poll();
                head = queued.peek();
            }
            if (head == null) usedOfHead = 0;
            return at;
        }
    }

    /** Samples in an Opus packet at 48 kHz, from its first byte (RFC 6716, section 3.1). */
    static int samples(byte toc) {
        int config = (toc & 0xff) >> 3;
        int frame;
        if (config < 12) frame = new int[]{480, 960, 1920, 2880}[config & 3];      // SILK
        else if (config < 16) frame = (config & 1) == 0 ? 480 : 960;               // hybrid
        else frame = new int[]{120, 240, 480, 960}[config & 3];                    // CELT
        // Packets of code 1 and 2 hold two frames; code 3 says how many in its next byte, rare here
        int code = toc & 3;
        return code == 0 ? frame : frame * 2;
    }

    /** A timestamp in microseconds (8 bytes, big-endian), then the data. */
    static byte[] timed(long ptsUs, byte[] data, int offset, int length) {
        return java.nio.ByteBuffer.allocate(8 + length).putLong(ptsUs).put(data, offset, length).array();
    }

    void stop() {
        running = false;
        if (drainThread != null) {
            try { drainThread.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            drainThread = null;
        }
        if (codec != null) {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            codec = null;
        }
    }
}
