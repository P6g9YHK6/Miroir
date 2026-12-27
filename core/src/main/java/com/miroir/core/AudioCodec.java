package com.miroir.core;

/** Encodes the phone's sound, 16-bit PCM, for listeners. */
public interface AudioCodec extends Module {
    /** Its name in the settings, the session and RTSP: "opus". */
    String name();

    /** The sample rate it takes; 0 when it takes the recording's own. */
    int sampleRate();

    /** Starts encoding {@code channels} of sound; throws when the phone can't. */
    Encoder open(int channels, Outputs out) throws Exception;

    /** The same at {@code rate}, for a codec that takes the recording's own rate. */
    default Encoder open(int rate, int channels, Outputs out) throws Exception { return open(channels, out); }

    /**
     * Encoded only while a viewer asks for it (see Hub's sound and soundWanted), rather than with
     * every recording.
     */
    default boolean onDemand() { return false; }

    interface Encoder {
        void feed(byte[] pcm, int length, long ptsUs);

        void stop();

        /** What every new listener of its own stream gets first. */
        byte[] header();

        /** What its packets are, for the formats. */
        SoundTrack track();
    }

    /** Where the sound goes once encoded. */
    final class Outputs {
        /** Its own stream, such as WebM for the viewer page. */
        public final FanOut stream;
        /** Bare packets for RTSP, each with its time in front: see {@link #timed}. */
        public final FanOut packets;
        /** Each packet, for the formats; null when none takes them. */
        public final SoundListener live;

        public Outputs(FanOut stream, FanOut packets, SoundListener live) {
            this.stream = stream;
            this.packets = packets;
            this.live = live;
        }
    }

    /** A timestamp in microseconds (8 bytes, big-endian), then the data. */
    static byte[] timed(long ptsUs, byte[] data, int offset, int length) {
        return java.nio.ByteBuffer.allocate(8 + length).putLong(ptsUs).put(data, offset, length).array();
    }
}
