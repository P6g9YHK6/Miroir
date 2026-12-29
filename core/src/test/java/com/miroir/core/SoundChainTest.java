package com.miroir.core;

import android.content.Context;
import android.media.AudioFormat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;

/** The phone's sound comes in at the source's place: what's above it works on what's before it. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SoundChainTest {
    /** A volume: 0 silences, else it halves. */
    static final class Volume implements AudioMod {
        final String id;
        Volume(String id) { this.id = id; }
        @Override public String id() { return id; }
        @Override public AudioStep step() {
            return new AudioStep() {
                String v = "";
                @Override public String value() { return v; }
                @Override public void set(String value) { v = value; }
                @Override public String summary(Context c) { return v; }
                @Override public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) {
                    if (v.equals("0")) SoundMix.silence(pcm, bytes, encoding);
                    else SoundMix.gain(pcm, bytes, encoding, .5f);
                }
            };
        }
    }

    /** Adds a fixed sound in, as a microphone would. */
    static final class Tone implements AudioMod {
        @Override public String id() { return "tone"; }
        @Override public AudioStep step() {
            return new AudioStep() {
                @Override public String value() { return ""; }
                @Override public void set(String value) {}
                @Override public String summary(Context c) { return ""; }
                @Override public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) {
                    SoundMix.add(pcm, pcm16(100, 100), bytes, encoding);
                }
            };
        }
    }

    static byte[] pcm16(int... samples) {
        byte[] b = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; i++) {
            b[2 * i] = (byte) samples[i];
            b[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        return b;
    }

    static byte[] run(String json) {
        Composer<AudioStep> c = new Composer<>(Arrays.<ModKind<AudioStep>>asList(new Volume("volume"), new Tone()));
        c.load(json);
        byte[] pcm = pcm16(1000, -1000), spare = new byte[pcm.length];
        SoundChain.run(c.chain(), pcm, pcm.length, spare, AudioFormat.ENCODING_PCM_16BIT, 48000, 2);
        return pcm;
    }

    @Test
    public void theSourceFirstIsTheChainAsBefore() {
        assertArrayEquals(pcm16(1000, -1000), run("[]"));
        assertArrayEquals(pcm16(0, 0), run("[{\"kind\":\"volume\",\"set\":\"0\"}]"));
        assertArrayEquals(pcm16(500, -500), run("[{\"kind\":\"source\"},{\"kind\":\"volume\"}]"));
    }

    @Test
    public void stepsAboveTheSourceLeaveItAlone() {
        assertArrayEquals(pcm16(1000, -1000), run("[{\"kind\":\"volume\",\"set\":\"0\"},{\"kind\":\"source\"}]"));
        // A tone muted above the source, the phone's sound kept
        assertArrayEquals(pcm16(1000, -1000), run("[{\"kind\":\"tone\"},{\"kind\":\"volume\",\"set\":\"0\"},{\"kind\":\"source\"}]"));
        // Halved above it, the tone alone; the phone's sound added as it is
        assertArrayEquals(pcm16(1050, -950), run("[{\"kind\":\"tone\"},{\"kind\":\"volume\"},{\"kind\":\"source\"}]"));
        // Off above it: as if the source were first
        assertArrayEquals(pcm16(500, -500), run("[{\"kind\":\"volume\",\"on\":false},{\"kind\":\"source\"},{\"kind\":\"volume\"}]"));
    }
}
