package com.miroir.mp4;

import com.miroir.core.Hub;
import com.miroir.core.SoundTrack;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The phone turns while a viewer watches /live.mp4: the connection stays, a second init segment at
 * the new size comes before the new encoder's keyframe, and picture and sound times go on. The
 * file lands in build/live-mp4 for the browsers (scripts/live-mp4-test.mjs).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class Mp4FormatTurnTest {
    private static final long START_US = 1_000_000_000L;
    private static final long FRAME_US = 1_000_000L / 24;
    /** The encoder rebuilt at the new size: no frames for that long */
    private static final long REBUILD_US = 400_000;
    private static final SoundTrack OPUS = new SoundTrack("opus", 48_000, 2, null);

    private static Hub hub(Hub.Video[] video) {
        return (Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, args) -> {
            switch (m.getName()) {
                case "awaitVideo": return video[0];
                case "sound": return OPUS;
                case "paused": return false;
                case "viewerJoined": return 1;
                default: return null;
            }
        });
    }

    private static byte[][] parameterSets(byte[] frame) {
        byte[][] ps = new byte[2][];
        for (byte[] nal : com.miroir.core.Nals.units(frame, 0, frame.length)) {
            if ((nal[0] & 0x1f) == 7) ps[0] = nal;
            if ((nal[0] & 0x1f) == 8) ps[1] = nal;
        }
        return ps;
    }

    private static boolean key(byte[] frame) {
        for (byte[] nal : com.miroir.core.Nals.units(frame, 0, frame.length)) if ((nal[0] & 0x1f) == 5) return true;
        return false;
    }

    private static final class Box {
        final String type;
        final int at, size;
        Box(String type, int at, int size) { this.type = type; this.at = at; this.size = size; }
    }

    private static List<Box> top(byte[] b) {
        List<Box> out = new ArrayList<>();
        for (int at = 0; at < b.length; ) {
            int size = ByteBuffer.wrap(b).getInt(at);
            assertTrue("box size " + size + " at " + at, size >= 8 && at + size <= b.length);
            out.add(new Box(new String(b, at + 4, 4, StandardCharsets.US_ASCII), at, size));
            at += size;
        }
        return out;
    }

    private static int find(byte[] b, int from, String type) {
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        outer:
        for (int i = from + 4; i + 4 <= b.length; i++) {
            for (int j = 0; j < 4; j++) if (b[i + j] != t[j]) continue outer;
            return i - 4;
        }
        throw new AssertionError(type + " not found");
    }

    @Test
    public void aTurnKeepsTheConnectionAndGoesOnAtTheNewSize() throws Exception {
        List<byte[]> wide = LiveMp4Test.frames(LiveMp4Test.read("picture.h264"));
        List<byte[]> tall = LiveMp4Test.frames(LiveMp4Test.read("picture-turned.h264"));
        byte[][] w = parameterSets(wide.get(0)), t = parameterSets(tall.get(0));
        Hub.Video[] video = {new Hub.Video(w[0], w[1], 320, 240, "avc1.42c00d")};
        Mp4Format mp4 = new Mp4Format();
        mp4.attach(hub(video));
        mp4.videoConfig(com.miroir.core.CodecConfig.h264(w[0], w[1]), 320, 240);

        byte[] got;
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket served = server.accept()) {
            Thread serving = new Thread(() -> {
                try { mp4.serve("/live.mp4", served, Collections.<String, String>emptyMap(), "t=1"); } catch (IOException ignored) {}
            });
            serving.start();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            Thread reading = new Thread(() -> {
                try (InputStream in = client.getInputStream()) {
                    byte[] b = new byte[8192];
                    for (int n; (n = in.read(b)) > 0; ) all.write(b, 0, n);
                } catch (IOException ignored) {}
            });
            reading.start();
            for (int i = 0; i < 200 && mp4.viewers() == 0; i++) Thread.sleep(10);
            assertEquals(1, mp4.viewers());

            // Sound all along; the picture: 2 s wide, the rebuild, then 2 s tall from its keyframe
            List<byte[]> sound = LiveMp4Test.packets("sound.opus.packets");
            long soundAt = START_US;
            int s = 0;
            long turnAt = START_US + 48 * FRAME_US + REBUILD_US;
            for (int i = 0; i < 96; i++) {
                boolean turned = i >= 48;
                long at = turned ? turnAt + (i - 48) * FRAME_US : START_US + i * FRAME_US;
                while (s < sound.size() && soundAt <= at) {
                    byte[] packet = sound.get(s++);
                    int n = com.miroir.opus.OpusCodec.samples(packet[0]);
                    mp4.soundPacket(OPUS, packet, n, soundAt);
                    soundAt += n * 1_000_000L / 48_000;
                }
                if (i == 48) {
                    mp4.videoReplaced();
                    // A leftover of the old encoder: never sent
                    byte[] old = wide.get(5);
                    mp4.videoFrame(old, old.length, at - 1000, false);
                    video[0] = new Hub.Video(t[0], t[1], 240, 320, "avc1.42c00d");
                    mp4.videoConfig(com.miroir.core.CodecConfig.h264(t[0], t[1]), 240, 320);
                }
                byte[] f = turned ? tall.get(i - 48) : wide.get(i);
                mp4.videoFrame(f, f.length, at, key(f));
                // Each frame leaves once the next one comes: a little time for the viewer's thread
                Thread.sleep(2);
            }
            Thread.sleep(200);
            assertEquals("still connected", 1, mp4.viewers());
            mp4.closeAll();
            serving.join(3000);
            reading.join(3000);
            byte[] http = all.toByteArray();
            String text = new String(http, StandardCharsets.ISO_8859_1);
            int body = text.indexOf("\r\n\r\n") + 4;
            got = Arrays.copyOfRange(http, body, http.length);
        }

        List<Box> boxes = top(got);
        List<Integer> inits = new ArrayList<>();
        for (int i = 0; i < boxes.size(); i++) if (boxes.get(i).type.equals("moov")) inits.add(i);
        assertEquals("one init segment, then a second for the new size", 2, inits.size());
        assertEquals("ftyp", boxes.get(inits.get(1) - 1).type);
        ByteBuffer bb = ByteBuffer.wrap(got);
        int stsd = find(got, boxes.get(inits.get(1)).at, "stsd");
        assertEquals(240, bb.getShort(stsd + 16 + 8 + 24));
        assertEquals(320, bb.getShort(stsd + 16 + 8 + 26));

        long lastVideo = -1, lastSound = -1, soundGap = 0;
        int lastSeq = 0, framesAfter = 0;
        boolean first = true;
        for (int i = 0; i < boxes.size(); i++) {
            Box b = boxes.get(i);
            if (!b.type.equals("moof")) continue;
            int track = bb.getInt(find(got, b.at, "tfhd") + 12);
            long time = bb.getLong(find(got, b.at, "tfdt") + 12);
            if (track == 1) {
                assertTrue("decode times keep increasing", time > lastVideo);
                int seq = bb.getInt(find(got, b.at, "mfhd") + 12);
                assertTrue("fragment numbers keep increasing", seq > lastSeq);
                lastSeq = seq;
                lastVideo = time;
                if (i > inits.get(1)) {
                    int flags = bb.getInt(find(got, b.at, "trun") + 28);
                    if (first) assertEquals("the new encoder's keyframe first", 0x02000000, flags);
                    first = false;
                    framesAfter++;
                }
            } else {
                long us = time * 1_000_000 / 48_000;
                if (lastSound >= 0) soundGap = Math.max(soundGap, us - lastSound);
                lastSound = us;
            }
        }
        assertTrue("frames of the new size came: " + framesAfter, framesAfter >= 46);
        assertTrue("sound went on through the turn, longest gap " + soundGap + " us", soundGap < 150_000);

        File dir = new File("build/live-mp4");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        File file = new File(dir, "live-turn-opus.mp4");
        try (FileOutputStream f = new FileOutputStream(file)) { f.write(got); }
        ffprobeSeesBothSizes(file);
    }

    /** Where FFmpeg is installed: it skips the second moov, so the new size has to come in band too. */
    private static void ffprobeSeesBothSizes(File file) throws Exception {
        Process p;
        try {
            p = new ProcessBuilder("ffprobe", "-v", "error", "-select_streams", "v", "-show_entries", "frame=width,height",
                "-of", "csv=p=0", file.getPath()).redirectErrorStream(true).start();
        } catch (IOException e) {
            return;
        }
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        p.waitFor();
        assertTrue(out, out.contains("320,240"));
        assertTrue(out, out.contains("240,320"));
    }
}
