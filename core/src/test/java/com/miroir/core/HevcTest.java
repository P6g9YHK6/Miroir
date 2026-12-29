package com.miroir.core;

import com.miroir.testing.HevcStream;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class HevcTest {
    @Test
    public void readsTheSpsOfLibx265sStream() throws Exception {
        HevcStream s = HevcStream.load();
        Hevc.Sps sps = Hevc.parse(s.sps);
        assertEquals(320, sps.width);
        assertEquals(240, sps.height);
        assertEquals(1, sps.profile);       // Main
        assertEquals(60, sps.level);        // 2.0, as ffprobe says
        assertEquals(1, sps.chroma);
        assertEquals(8, sps.lumaBits);
        assertEquals("hvc1.1.6.L60.90", Hevc.codecString(s.sps));
        assertEquals(30, s.frames.size());
        assertTrue(s.keys.get(0));
    }

    @Test
    public void findsTheSetsInCodecSpecificData() throws Exception {
        HevcStream s = HevcStream.load();
        byte[] csd = CodecConfig.h265(s.vps, s.sps, s.pps).annexB();
        CodecConfig c = Hevc.fromAnnexB(csd, 0, csd.length);
        assertTrue(c.isH265());
        assertArrayEquals(s.sps, c.get(1));
        assertEquals("hvc1.1.6.L60.90", c.codecString());
    }

    /** /live.mp4 and /video.mp4 in H.265: hvc1 with hvcC, which ffmpeg decodes frame by frame. */
    @Test
    public void fragmentedMp4InH265DecodesInFfmpeg() throws Exception {
        Assume.assumeTrue(HevcStream.ffmpeg());
        HevcStream s = HevcStream.load();
        Fmp4Muxer m = new Fmp4Muxer(CodecConfig.h265(s.vps, s.sps, s.pps), 320, 240);
        File f = File.createTempFile("hevc", ".mp4");
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(m.initSegment());
            for (int i = 0; i < s.frames.size(); i++) {
                byte[] fr = s.frames.get(i);
                o.write(m.fragment(fr, 0, fr.length, i * 33_333L, 33_333, s.keys.get(i)));
            }
        }
        assertEquals("hevc", HevcStream.probeCodec(f));
        assertTrue(HevcStream.run("ffprobe", "-v", "error", "-show_entries", "stream=codec_tag_string", "-of", "csv=p=0", f.getPath()).contains("hvc1"));
        assertEquals(30, HevcStream.decodedFrames("-i", f.getPath()));
        f.delete();
    }
}
