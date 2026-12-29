package com.miroir.whip;

import com.miroir.core.AudioClock;
import com.miroir.core.FanOut;
import com.miroir.core.RawRecord;
import com.miroir.core.Rtp;

import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * The stream as a WHIP session sends it: the encoder's H.264 records and Opus packets, cut into
 * RTP by the rtp module, with Sender Reports to line them up.
 */
final class WhipMedia implements WhipSession.Media {
    private static final long REPORT_MS = 5000;
    private static final long KEYFRAME_GAP_MS = 500;
    private static final byte[] CNAME = "miroir".getBytes(StandardCharsets.US_ASCII);

    private final FanOut video, audio;
    private final Rtp.Track videoTrack, audioTrack;
    private final long videoOffset, audioOffset;
    private final Runnable keyframe;
    // FanOut serves a viewer while its socket is open: this one closes with the session
    private final Socket open = new Socket();
    private long lastKeyframe;

    /** {@code video} or {@code audio} null to leave that track out. */
    WhipMedia(FanOut video, Rtp.Track videoTrack, FanOut audio, Rtp.Track audioTrack, Runnable keyframe, long seed) {
        this.video = video;
        this.audio = audio;
        this.videoTrack = videoTrack;
        this.audioTrack = audioTrack;
        this.keyframe = keyframe;
        videoOffset = seed & 0xffffffffL;
        audioOffset = (seed >>> 32) & 0xffffffffL;
    }

    @Override public void run(WhipSession.Sender sender) throws IOException {
        Thread sound = null;
        if (audio != null) {
            sound = new Thread(() -> audio.serve(open, new FanOut.Sink() {
                @Override public void write(byte[] chunk) throws IOException { sendAudio(sender, chunk); }
                @Override public void missed(int chunks) { audioTrack.missed(chunks); }
            }, false), "WhipAudio");
            sound.setDaemon(true);
            sound.start();
        }
        Thread reports = new Thread(() -> reports(sender), "WhipReports");
        reports.setDaemon(true);
        reports.start();
        try {
            if (video != null) {
                video.serve(open, new FanOut.Sink() {
                    @Override public void write(byte[] chunk) throws IOException { sendVideo(sender, chunk); }
                    @Override public void missed(int chunks) { videoTrack.missed(chunks); }
                }, true);
            } else if (sound != null) {
                sound.join();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            close();
            reports.interrupt();
            if (videoTrack != null) videoTrack.close();
            if (audioTrack != null) audioTrack.close();
        }
    }

    void close() {
        try { open.close(); } catch (IOException ignored) {}
    }

    private void sendVideo(WhipSession.Sender sender, byte[] record) throws IOException {
        if (record.length < RawRecord.HEADER) return;
        ByteBuffer b = ByteBuffer.wrap(record);
        int size = b.getInt();
        b.get();
        long ptsUs = b.getLong();
        videoTrack.h264(record, RawRecord.HEADER, Math.min(size, record.length - RawRecord.HEADER),
            videoOffset + ptsUs * 9 / 100, (data, length) -> sender.rtp(data, length, true));
    }

    /** A timed Opus packet: its time in µs, then the packet. */
    private void sendAudio(WhipSession.Sender sender, byte[] chunk) throws IOException {
        if (chunk.length <= 8) return;
        long ptsUs = ByteBuffer.wrap(chunk).getLong();
        audioTrack.audio(chunk, 8, chunk.length - 8, audioOffset + ptsUs * 48 / 1000, 0,
            (data, length) -> sender.rtp(data, length, false));
    }

    /** A Sender Report per track, both on the one clock, each with its CNAME. */
    private void reports(WhipSession.Sender sender) {
        long wait = 500;
        try {
            while (sender.open()) {
                Thread.sleep(wait);
                wait = REPORT_MS;
                long nowMs = System.currentTimeMillis(), nowUs = AudioClock.nowUs();
                if (videoTrack != null) report(sender, videoTrack, videoTrack.senderReport(nowMs, videoOffset + nowUs * 9 / 100));
                if (audioTrack != null) report(sender, audioTrack, audioTrack.senderReport(nowMs, audioOffset + nowUs * 48 / 1000));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // the session ended
        }
        close();
    }

    private static void report(WhipSession.Sender sender, Rtp.Track track, byte[] sr) throws IOException {
        if (sr == null) return;
        byte[] p = withCname(sr, track.ssrc());
        sender.rtcp(p, p.length);
    }

    /** The report followed by an SDES with the CNAME, as a compound packet must have (RFC 3550 6.1). */
    static byte[] withCname(byte[] sr, int ssrc) {
        int item = 2 + CNAME.length, chunk = (4 + item + 1 + 3) & ~3;
        ByteBuffer b = ByteBuffer.allocate(sr.length + 4 + chunk);
        b.put(sr);
        b.put((byte) 0x81).put((byte) 202).putShort((short) (chunk / 4));
        b.putInt(ssrc).put((byte) 1).put((byte) CNAME.length).put(CNAME);
        return b.array();
    }

    @Override public void keyframe() {
        long now = System.currentTimeMillis();
        synchronized (this) {
            if (now - lastKeyframe < KEYFRAME_GAP_MS) return;
            lastKeyframe = now;
        }
        keyframe.run();
    }

    @Override public void rtcp(byte[] data, int length) {
        if (videoTrack != null) videoTrack.rtcp(data, 0, length);
        if (audioTrack != null) audioTrack.rtcp(data, 0, length);
    }
}
