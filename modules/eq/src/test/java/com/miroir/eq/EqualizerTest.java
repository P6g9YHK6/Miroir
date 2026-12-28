package com.miroir.eq;

import android.media.AudioFormat;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class EqualizerTest {

    /** A tone at {@code hz}, 16-bit stereo, both channels the same. */
    private static byte[] tone(double hz, int rate, double amp, int seconds) {
        ByteBuffer b = ByteBuffer.allocate(rate * seconds * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < rate * seconds; i++) {
            short s = (short) Math.round(amp * 32767 * Math.sin(2 * Math.PI * hz * i / rate));
            b.putShort(s).putShort(s);
        }
        return b.array();
    }

    /** Loudness of the left channel over the last half, past the filters' start. */
    private static double rms(byte[] pcm) {
        ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        double sum = 0;
        int n = 0;
        for (int i = pcm.length / 2; i + 3 < pcm.length; i += 4, n++) { double s = b.getShort(i); sum += s * s; }
        return Math.sqrt(sum / n);
    }

    private static double gainDb(String setting, double hz) {
        Equalizer eq = new Equalizer();
        eq.set(setting);
        byte[] pcm = tone(hz, 48000, 0.1, 1);
        double before = rms(pcm);
        eq.process(pcm, pcm.length, AudioFormat.ENCODING_PCM_16BIT, 48000, 2);
        return 20 * Math.log10(rms(pcm) / before);
    }

    @Test public void readsItsSettings() {
        assertNull(Equalizer.parse("off"));
        assertNull(Equalizer.parse(""));
        assertNull(Equalizer.parse("loud"));
        assertNull(Equalizer.parse("custom 0,0,0,0,0"));
        assertNull(Equalizer.parse("custom 1,2,3"));
        assertArrayEquals(new int[]{6, 3, 0, 0, 0}, Equalizer.parse("bass"));
        assertArrayEquals(new int[]{12, 0, -12, 3, 1}, Equalizer.parse("custom 20, 0,-30,3,1"));
    }

    @Test public void keepsItsSettingAsOneLine() {
        Equalizer eq = new Equalizer();
        assertEquals("voice", eq.value());
        eq.set("custom 20, 0,-30,3,1");
        assertEquals("custom 12,0,-12,3,1", eq.value());
        assertEquals(3, eq.picked());
        assertArrayEquals(new int[]{12, 0, -12, 3, 1}, eq.levels());
        // A preset hides the bands, custom again brings them back
        eq.pick(2);
        assertEquals("bass", eq.value());
        assertNull(eq.levels());
        eq.pick(3);
        assertEquals("custom 12,0,-12,3,1", eq.value());
        eq.set("loud");
        assertEquals("voice", eq.value());
    }

    @Test public void flatLeavesTheSoundAlone() {
        Equalizer eq = new Equalizer();
        eq.set("custom 0,0,0,0,0");
        byte[] pcm = tone(1000, 48000, 0.5, 1), copy = pcm.clone();
        eq.process(pcm, pcm.length, AudioFormat.ENCODING_PCM_16BIT, 48000, 2);
        assertArrayEquals(copy, pcm);
    }

    @Test public void aBandLiftsItsOwnFrequencyAndLeavesTheOthers() {
        // +12 dB at 910 Hz, with 12 dB taken off first so nothing clips: 0 there, about -12 far away
        assertEquals(0, gainDb("custom 0,0,12,0,0", 910), 0.5);
        assertEquals(-12, gainDb("custom 0,0,12,0,0", 60), 1);
        assertEquals(-12, gainDb("custom 0,0,12,0,0", 14000), 1);
    }

    @Test public void aCutLowersItsFrequency() {
        assertEquals(-12, gainDb("custom -12,0,0,0,0", 60), 0.7);
        assertEquals(0, gainDb("custom -12,0,0,0,0", 3600), 0.5);
    }

    @Test public void voiceKeepsSpeechAndDropsRumble() {
        assertTrue(gainDb("voice", 3600) - gainDb("voice", 60) > 8);
    }

    @Test public void bandsAboveWhatTheRateCarriesAreLeftOut() {
        Equalizer eq = new Equalizer();
        eq.set("custom 0,0,0,0,12");
        // 8 kHz sampling carries up to 4 kHz: no 14 kHz band, and no head room made for it
        byte[] pcm = tone(1000, 8000, 0.1, 1);
        double before = rms(pcm);
        eq.process(pcm, pcm.length, AudioFormat.ENCODING_PCM_16BIT, 8000, 2);
        assertEquals(0, 20 * Math.log10(rms(pcm) / before), 0.3);
    }
}
