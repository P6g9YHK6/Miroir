package com.miroir.core;

import android.media.MediaCodec;
import android.media.MediaFormat;


import java.nio.ByteBuffer;
import java.util.ArrayDeque;

/**
 * A MediaCodec sound encoder fed with captured 16-bit PCM. Each packet it makes keeps the time
 * its first sample was recorded: encoders count their output times on from the first buffer and
 * miss the gaps, so the times are kept here.
 */
public abstract class SoundEncoder {

    public final int rate, channels;
    private final String name;
    private MediaCodec codec;
    private Thread drainThread;
    private volatile boolean running;
    private boolean warnedFull;
    /** When each queued buffer was recorded, and how many samples it holds. */
    private final ArrayDeque<long[]> queued = new ArrayDeque<>();
    /** Samples of the oldest queued buffer already in a packet. */
    private long usedOfHead;

    public SoundEncoder(String name, int rate, int channels) {
        this.name = name;
        this.rate = rate;
        this.channels = channels;
    }

    /** A packet out of the encoder, {@code samples} long, recorded from {@code ptsUs} on. */
    protected abstract void onPacket(byte[] packet, int size, int samples, long ptsUs);

    /** How many samples per channel {@code packet} holds. */
    protected abstract int samples(byte[] packet, int size);

    /** Throws if the device has no such encoder. */
    public void start(MediaFormat f) throws Exception {
        f.setInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT);
        MediaCodec c = MediaCodec.createEncoderByType(f.getString(MediaFormat.KEY_MIME));
        try {
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            c.start();
        } catch (RuntimeException e) {
            c.release();
            throw e;
        }
        codec = c;
        running = true;
        drainThread = new Thread(this::drain, name + "Drain");
        drainThread.setDaemon(true);
        drainThread.start();
    }

    /**
     * Called from the audio capture thread with interleaved 16-bit samples, the first of them
     * recorded at {@code ptsUs} on the picture's clock (see {@link AudioClock}).
     */
    public void feed(byte[] pcm, int length, long ptsUs) {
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
                        ErrorReporter.get().info(ErrorReporter.Source.AUDIO_CAPTURE, name + " encoder busy, dropping audio");
                    }
                    return;
                }
                ByteBuffer in = c.getInputBuffer(idx);
                if (in == null) return;
                in.clear();
                int n = Math.min(in.remaining(), length - offset);
                n -= n % (2 * channels); // whole sample frames only
                long at = ptsUs + (long) (offset / (2 * channels)) * 1_000_000L / rate;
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
        // Its own reference: stop() nulls the field once it gave up waiting for this thread
        MediaCodec codec = this.codec;
        if (codec == null) return;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] packet = new byte[4000];
        while (running) {
            try {
                int idx = codec.dequeueOutputBuffer(info, 100_000);
                if (idx < 0) continue;
                // Config buffers carry the codec's own header; the muxers build theirs
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                    ByteBuffer buf = codec.getOutputBuffer(idx);
                    if (buf != null) {
                        if (packet.length < info.size) packet = new byte[info.size];
                        buf.position(info.offset);
                        buf.get(packet, 0, info.size);
                        int count = samples(packet, info.size);
                        onPacket(packet, info.size, count, take(count));
                    }
                }
                codec.releaseOutputBuffer(idx, false);
            } catch (RuntimeException e) {
                // Stopped meanwhile is quiet; a codec or muxer failing ends the sound, not the app
                if (running) ErrorReporter.get().error(ErrorReporter.Source.AUDIO_CAPTURE, name + " drain stopped: " + e);
                break;
            }
        }
    }

    /** When the next {@code count} samples out of the encoder were recorded, and moves past them. */
    public long take(int count) {
        synchronized (queued) {
            long[] head = queued.peek();
            if (head == null) return AudioClock.nowUs();
            long at = head[0] + usedOfHead * 1_000_000L / rate;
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

    /** For tests: buffers as if queued, each {when, samples}. */
    public void queued(long[][] buffers) {
        synchronized (queued) { for (long[] b : buffers) queued.add(b.clone()); }
    }

    public void stop() {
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
