package com.miroir.whip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import com.miroir.core.AudioClock;
import com.miroir.core.FanOut;
import com.miroir.core.Hub;
import com.miroir.core.Login;
import com.miroir.core.AuthLimiter;
import com.miroir.core.Modules;
import com.miroir.core.Push;
import com.miroir.core.RawRecord;
import com.miroir.core.Rtsp;
import com.miroir.rtp.RtpFormat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Pushes a real H.264 and Opus stream to a WHIP server, such as a local MediaMTX. Runs only with
 * WHIP_TEST_URL, WHIP_TEST_H264 (Annex B) and WHIP_TEST_OGG (Ogg Opus, 20 ms frames) set;
 * WHIP_TEST_SECONDS says how long it sends, WHIP_TEST_TOKEN a Bearer token.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhipLiveTest {

    @Test public void pushesToTheServer() throws Exception {
        String url = System.getenv("WHIP_TEST_URL");
        assumeTrue(url != null && !url.isEmpty());
        List<byte[]> frames = frames(Files.readAllBytes(Paths.get(System.getenv("WHIP_TEST_H264"))));
        List<byte[]> opus = oggPackets(Files.readAllBytes(Paths.get(System.getenv("WHIP_TEST_OGG"))));
        String s = System.getenv("WHIP_TEST_SECONDS");
        int seconds = s != null ? Integer.parseInt(s) : 10;

        FanOut video = new FanOut(30, null), audio = new FanOut(50, null);
        byte[][] sets = parameterSets(frames.get(0));
        Rtsp.Feed feed = feed(video, audio, new Hub.Video(sets[0], sets[1], 640, 360, "avc1"));
        WhipTarget whip = new WhipTarget(0);
        Modules.install(Arrays.asList(new RtpFormat(), whip));
        whip.start(url, System.getenv("WHIP_TEST_TOKEN"), feed);

        long startUs = AudioClock.nowUs(), end = System.currentTimeMillis() + seconds * 1000L;
        int f = 0, a = 0;
        long sentFor = 0;
        boolean wasSending = false;
        while (System.currentTimeMillis() < end) {
            long nowUs = AudioClock.nowUs() - startUs;
            // 30 frames a second, a 20 ms Opus packet every 20 ms
            while (f * 1_000_000L / 30 <= nowUs) {
                byte[] frame = frames.get(f % frames.size());
                video.publish(RawRecord.make(null, frame, startUs + f * 1_000_000L / 30, key(frame)), key(frame));
                f++;
            }
            while (a * 20_000L <= nowUs) {
                byte[] p = opus.get(a % opus.size());
                audio.publish(ByteBuffer.allocate(8 + p.length).putLong(startUs + a * 20_000L).put(p).array(), true);
                a++;
            }
            if (whip.state() == Push.State.LIVE) { wasSending = true; sentFor += 5; }
            Thread.sleep(5);
        }
        Push.State last = whip.state();
        String detail = whip.error();
        whip.stop();
        System.out.println("WHIP: " + f + " frames, " + a + " Opus packets, sending for ~" + sentFor + " ms, last " + last + " " + detail);
        assertEquals("ended as " + last + ": " + detail, Push.State.LIVE, last);
        assumeTrue(wasSending);
    }

    private static Rtsp.Feed feed(FanOut video, FanOut audio, Hub.Video v) {
        return new Rtsp.Feed() {
            @Override public boolean live() { return true; }
            @Override public Hub.Video awaitVideo(long ms) { return v; }
            @Override public int fps() { return 30; }
            @Override public String audioCodec() { return "opus"; }
            @Override public int audioRate() { return 48000; }
            @Override public int audioChannels() { return 2; }
            @Override public FanOut videoFeed() { return video; }
            @Override public FanOut audioFeed() { return audio; }
            @Override public Login login() { return null; }
            @Override public AuthLimiter limiter() { return null; }
            @Override public int viewerIn(String address, Map<String, String> headers) { return 1; }
            @Override public void viewerOut(int id) {}
            @Override public void viewersChanged() {}
            @Override public boolean soundOnly() { return false; }
        };
    }

    /** Annex B cut into frames: a new one at each first slice, or SPS, PPS or SEI after a slice. */
    static List<byte[]> frames(byte[] annexB) {
        List<int[]> nals = new ArrayList<>();
        int i = 0, n = annexB.length;
        while (i + 3 < n) {
            if (annexB[i] == 0 && annexB[i + 1] == 0 && (annexB[i + 2] == 1 || (annexB[i + 2] == 0 && annexB[i + 3] == 1))) {
                int start = i;
                i += annexB[i + 2] == 1 ? 3 : 4;
                nals.add(new int[]{start, i});
            } else {
                i++;
            }
        }
        List<byte[]> frames = new ArrayList<>();
        int frameStart = 0;
        boolean slice = false;
        for (int k = 0; k < nals.size(); k++) {
            int type = annexB[nals.get(k)[1]] & 0x1f;
            boolean isSlice = type == 1 || type == 5;
            if (slice && (isSlice || type == 6 || type == 7 || type == 8)) {
                frames.add(Arrays.copyOfRange(annexB, frameStart, nals.get(k)[0]));
                frameStart = nals.get(k)[0];
                slice = false;
            }
            if (isSlice) slice = true;
        }
        frames.add(Arrays.copyOfRange(annexB, frameStart, n));
        return frames;
    }

    static boolean key(byte[] frame) {
        for (int i = 0; i + 3 < frame.length; i++) {
            if (frame[i] == 0 && frame[i + 1] == 0 && frame[i + 2] == 1 && (frame[i + 3] & 0x1f) == 5) return true;
        }
        return false;
    }

    /** The SPS and PPS of the first frame, without start codes. */
    static byte[][] parameterSets(byte[] frame) {
        byte[][] out = new byte[2][];
        List<Integer> starts = new ArrayList<>();
        for (int i = 0; i + 3 < frame.length; i++) {
            if (frame[i] == 0 && frame[i + 1] == 0 && frame[i + 2] == 1) starts.add(i + 3);
        }
        for (int k = 0; k < starts.size(); k++) {
            int from = starts.get(k), to = k + 1 < starts.size() ? starts.get(k + 1) - 3 : frame.length;
            while (to > from && frame[to - 1] == 0) to--;
            int type = frame[from] & 0x1f;
            if (type == 7) out[0] = Arrays.copyOfRange(frame, from, to);
            if (type == 8) out[1] = Arrays.copyOfRange(frame, from, to);
        }
        return out;
    }

    /** The audio packets of an Ogg Opus file, without its two header packets. */
    static List<byte[]> oggPackets(byte[] ogg) {
        List<byte[]> packets = new ArrayList<>();
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        int at = 0;
        while (at + 27 <= ogg.length) {
            int segments = ogg[at + 26] & 0xff, data = at + 27 + segments;
            for (int s = 0; s < segments; s++) {
                int len = ogg[at + 27 + s] & 0xff;
                packet.write(ogg, data, len);
                data += len;
                if (len < 255) {
                    packets.add(packet.toByteArray());
                    packet.reset();
                }
            }
            at = data;
        }
        return packets.subList(2, packets.size());
    }
}
