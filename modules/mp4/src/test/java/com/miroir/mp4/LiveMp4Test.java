package com.miroir.mp4;

import com.miroir.core.LiveSound;

import com.miroir.core.Fmp4Muxer;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Real H.264, Opus and AAC (made once with ffmpeg, in src/test/resources/live) put together the
 * way the phone serves /live.mp4. The files land in build/live-mp4, where CI's macOS job plays
 * them in Safari, Chrome and Firefox (scripts/live-mp4-test.mjs).
 */
public class LiveMp4Test {

    private static final long START_US = 1_000_000_000L; // the phone's clock: since it started
    private static final long FRAME_US = 1_000_000L / 24;

    static byte[] read(String name) throws IOException {
        try (InputStream in = LiveMp4Test.class.getResourceAsStream("/live/" + name)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    /** Packets each with a 4-byte length in front. */
    static List<byte[]> packets(String name) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(read(name));
        List<byte[]> out = new ArrayList<>();
        while (b.remaining() >= 4) {
            byte[] p = new byte[b.getInt()];
            b.get(p);
            out.add(p);
        }
        return out;
    }

    /** Annex-B split into frames at each access unit delimiter. */
    static List<byte[]> frames(byte[] annexB) {
        List<Integer> starts = new ArrayList<>();
        for (int i = 0; i + 4 < annexB.length; i++) {
            if (annexB[i] == 0 && annexB[i + 1] == 0 && annexB[i + 2] == 0 && annexB[i + 3] == 1 && (annexB[i + 4] & 0x1f) == 9) starts.add(i);
        }
        starts.add(annexB.length);
        List<byte[]> out = new ArrayList<>();
        for (int i = 0; i + 1 < starts.size(); i++) out.add(java.util.Arrays.copyOfRange(annexB, starts.get(i), starts.get(i + 1)));
        return out;
    }

    private static final class Timed {
        final long us; final byte[] data;
        Timed(long us, byte[] data) { this.us = us; this.data = data; }
    }

    private static byte[] live(boolean aac) throws IOException {
        List<byte[]> frames = frames(read("picture.h264"));
        byte[] sps = null, pps = null;
        for (byte[] nal : com.miroir.core.Nals.units(frames.get(0), 0, frames.get(0).length)) {
            if ((nal[0] & 0x1f) == 7) sps = nal;
            if ((nal[0] & 0x1f) == 8) pps = nal;
        }
        Fmp4Muxer video = new Fmp4Muxer(sps, pps, 320, 240);
        List<Timed> out = new ArrayList<>();
        for (int i = 0; i < frames.size(); i++) {
            byte[] f = frames.get(i);
            boolean key = false;
            for (byte[] nal : com.miroir.core.Nals.units(f, 0, f.length)) key |= (nal[0] & 0x1f) == 5;
            long at = START_US + i * FRAME_US;
            out.add(new Timed(at, video.fragment(f, 0, f.length, at, FRAME_US, key)));
        }
        // AAC-LC at 48 kHz in stereo: its AudioSpecificConfig, as the encoder gives it
        com.miroir.core.SoundTrack track = aac ? new com.miroir.core.SoundTrack("aac", 48_000, 2, new byte[]{0x11, (byte) 0x90})
            : new com.miroir.core.SoundTrack("opus", 48_000, 2, null);
        Fmp4Muxer.Sound sound = aac ? Fmp4Muxer.Sound.aac(track.config, 48_000, 2) : Fmp4Muxer.Sound.opus(2, 0);
        long[] at = {START_US};
        LiveSound gather = new LiveSound(track, sound, f -> out.add(new Timed(at[0], f)));
        for (byte[] p : packets(aac ? "sound.aac.packets" : "sound.opus.packets")) {
            int n = aac ? 1024 : com.miroir.opus.OpusCodec.samples(p[0]);
            gather.add(p, n, at[0]);
            at[0] += n * 1_000_000L / 48_000;
        }
        // In the order they'd leave the phone: a sound fragment once its last packet is out
        out.sort((a, b) -> Long.compare(a.us, b.us));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(video.initSegment(sound));
        for (Timed t : out) o.write(t.data);
        return o.toByteArray();
    }

    /** Top-level boxes, failing if any size doesn't add up. */
    static List<String> boxes(byte[] b) {
        List<String> types = new ArrayList<>();
        ByteBuffer bb = ByteBuffer.wrap(b);
        int at = 0;
        while (at < b.length) {
            int size = bb.getInt(at);
            assertTrue("box size " + size + " at " + at, size >= 8 && at + size <= b.length);
            types.add(new String(b, at + 4, 4, java.nio.charset.StandardCharsets.US_ASCII));
            at += size;
        }
        return types;
    }

    private static void check(byte[] mp4, String name) throws IOException {
        List<String> types = boxes(mp4);
        assertEquals("ftyp", types.get(0));
        assertEquals("moov", types.get(1));
        int fragments = (types.size() - 2) / 2;
        // 96 frames, and 4 s of sound in about 60 ms pieces
        assertTrue(name + " has " + fragments + " fragments", fragments > 96 + 50);
        File dir = new File("build/live-mp4");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        try (FileOutputStream f = new FileOutputStream(new File(dir, name))) { f.write(mp4); }
    }

    @Test
    public void pictureAndOpusMakeOnePlayableStream() throws IOException {
        check(live(false), "live-opus.mp4");
    }

    @Test
    public void pictureAndAacMakeOnePlayableStream() throws IOException {
        check(live(true), "live-aac.mp4");
    }
}
