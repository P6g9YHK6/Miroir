package com.miroir.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class LiveSoundTest {
    private static final SoundTrack OPUS = new SoundTrack("opus", 48_000, 2, null);

    private static LiveSound sound(List<byte[]> out) {
        return new LiveSound(OPUS, Fmp4Muxer.Sound.opus(2, 0), out::add);
    }

    /** 20 ms packets: three make a fragment */
    private static void add(LiveSound s, long ptsUs) { s.add(new byte[]{1, 2, 3}, 960, ptsUs); }

    @Test
    public void aShortGapSendsWhatWasGathered() {
        List<byte[]> out = new ArrayList<>();
        LiveSound s = sound(out);
        add(s, 0);
        add(s, 100_000);
        assertEquals(1, out.size());
    }

    /** What the last viewer left unsent would open the next one's stream seconds in the past. */
    @Test
    public void soundLeftFromBeforeIsDropped() {
        List<byte[]> out = new ArrayList<>();
        LiveSound s = sound(out);
        add(s, 0);
        add(s, 20_000);
        add(s, 8_000_000);
        assertEquals(0, out.size());
        add(s, 8_020_000);
        add(s, 8_040_000);
        assertEquals(1, out.size());
    }
}
