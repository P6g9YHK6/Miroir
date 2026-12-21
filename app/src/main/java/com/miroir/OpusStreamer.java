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
    private long samplesQueued;
    private boolean warnedFull;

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

    /** Called from the audio capture thread with interleaved 16-bit samples. */
    void feed(byte[] pcm, int length) {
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
                long ptsUs = samplesQueued * 1_000_000L / SAMPLE_RATE;
                if (n <= 0) {
                    c.queueInputBuffer(idx, 0, 0, ptsUs, 0); // hand the buffer back
                    return;
                }
                in.put(pcm, offset, n);
                c.queueInputBuffer(idx, 0, n, ptsUs, 0);
                samplesQueued += n / (2 * channels);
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
                        out.publish(WebmMuxer.cluster(info.presentationTimeUs / 1000, packet, 0, info.size), true);
                        if (packets != null && packets.size() > 0) {
                            packets.publish(timed(info.presentationTimeUs, packet, 0, info.size), true);
                        }
                    }
                }
                codec.releaseOutputBuffer(idx, false);
            } catch (IllegalStateException e) {
                break;
            }
        }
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
