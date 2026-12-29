package com.miroir.core;

import java.io.IOException;
import java.util.List;

/** RTP (RFC 3550): each track cut into packets, for RTSP to send. */
public interface Rtp extends Module {
    /** The ids of the codecs it carries, such as "h264". */
    List<String> carries();

    /** Where players find it, for the map: "rtsp://…/live". */
    String route();

    /** A new track with its payload type, clock rate, SSRC and first sequence number. */
    Track track(int payloadType, int clockRate, int ssrc, int firstSeq);

    /** It tells how its slowest viewer keeps up ({@link #worstDelivered}): auto quality follows it. */
    default boolean reportsPace() { return false; }

    /** The worst share delivered by one track since the last look, -1 with nothing to judge: as Format's. */
    default float worstDelivered() { return -1; }

    interface Out { void packet(byte[] data, int length) throws IOException; }

    interface Track {
        int ssrc();

        /** An encoded frame, Annex B, as packets with the marker on the last one. */
        void h264(byte[] annexB, int offset, int length, long timestamp, Out out) throws IOException;

        /** An H.265 frame by RFC 7798: whole NAL units, or fragmentation units for big ones. */
        default void h265(byte[] annexB, int offset, int length, long timestamp, Out out) throws IOException {
            throw new IOException("no H.265 here");
        }

        /** Sound as it comes, one chunk per packet; {@code bytesPerSample} 0 for a compressed codec. */
        void audio(byte[] data, int offset, int length, long timestamp, int bytesPerSample, Out out) throws IOException;

        /** A Sender Report saying the stream's time {@code ts} is {@code nowMs}, or null before the first packet. */
        byte[] senderReport(long nowMs, long ts);

        /** Frames the viewer lost for falling behind (its queue overflowed), never sent. */
        default void missed(int frames) {}

        /** RTCP the viewer sent back: its Receiver Reports tell what it lost on the way. True if one was about this track. */
        default boolean rtcp(byte[] data, int offset, int length) { return false; }

        /** The viewer is gone. */
        default void close() {}
    }
}
