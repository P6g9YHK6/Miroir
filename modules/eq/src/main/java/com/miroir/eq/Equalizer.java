package com.miroir.eq;

import android.media.AudioFormat;

import com.miroir.core.SoundMod;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Five bands, 60 Hz to 14 kHz, ±12 dB, on the recorded sound. Android's own equalizer only works
 * on sound being played, so these are the app's own filters: one peaking filter per band and
 * channel (the Audio EQ Cookbook's), a few multiplications a sample.
 */
public final class Equalizer implements SoundMod {
    /** The bands' centres, as Android's equalizer has them. */
    public static final int[] HZ = {60, 230, 910, 3600, 14000};
    static final int MAX_DB = 12;
    // Two octaves between centres: each band reaches halfway to the next
    private static final double Q = 0.9;

    /** Presets, in dB per band. Voice: less rumble, clearer consonants. */
    static final String[] PRESETS = {"voice", "music", "bass"};
    static final int[][] PRESET_DB = {{-6, -2, 1, 4, 1}, {3, 1, -1, 1, 3}, {6, 3, 0, 0, 0}};

    private volatile int[] db;  // null: off
    private int rate, channels;
    private int[] built;
    // Per band, its five coefficients; per band and channel, the last two inputs and outputs
    private double[][] coef;
    private double[][] state;
    private double preamp;

    @Override public String id() { return "eq"; }
    @Override public String label() { return "Equalizer"; }
    @Override public boolean on() { return db != null; }

    /** "off", a preset's name, or "custom 2,0,-1,3,1". */
    @Override
    public void set(String value) {
        db = parse(value);
    }

    /** The dB per band for a setting, or null for off (and anything it can't read). */
    static int[] parse(String value) {
        if (value == null) return null;
        value = value.trim();
        for (int i = 0; i < PRESETS.length; i++) if (PRESETS[i].equals(value)) return PRESET_DB[i].clone();
        if (!value.startsWith("custom")) return null;
        int[] d = bands(value.substring("custom".length()).trim());
        if (d == null) return null;
        for (int v : d) if (v != 0) return d;
        // Flat is the same as off, and costs nothing
        return null;
    }

    /** "2,0,-1,3,1" as five dB values, each kept within ±12; null if it isn't five numbers. */
    public static int[] bands(String s) {
        String[] parts = s.split(",");
        if (parts.length != HZ.length) return null;
        int[] d = new int[HZ.length];
        try {
            for (int i = 0; i < d.length; i++) d[i] = Math.max(-MAX_DB, Math.min(MAX_DB, Integer.parseInt(parts[i].trim())));
        } catch (NumberFormatException e) {
            return null;
        }
        return d;
    }

    @Override
    public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) {
        int[] d = db;
        if (d == null || bytes <= 0 || channels <= 0) return;
        if (d != built || rate != this.rate || channels != this.channels) build(d, rate, channels);
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0, ch = 0; i + 3 < bytes; i += 4, ch = (ch + 1) % channels)
                b.putFloat(i, (float) Math.max(-1, Math.min(1, filter(b.getFloat(i), ch))));
        } else if (encoding == AudioFormat.ENCODING_PCM_8BIT) {
            for (int i = 0, ch = 0; i < bytes; i++, ch = (ch + 1) % channels) {
                double y = filter(((pcm[i] & 0xff) - 128) / 128.0, ch);
                pcm[i] = (byte) (Math.max(-128, Math.min(127, Math.round(y * 128))) + 128);
            }
        } else {
            for (int i = 0, ch = 0; i + 1 < bytes; i += 2, ch = (ch + 1) % channels) {
                double y = filter((short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8)) / 32768.0, ch);
                int s = (int) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(y * 32768)));
                pcm[i] = (byte) s;
                pcm[i + 1] = (byte) (s >> 8);
            }
        }
    }

    private double filter(double x, int ch) {
        x *= preamp;
        for (int b = 0; b < coef.length; b++) {
            double[] c = coef[b], s = state[b * channels + ch];
            double y = c[0] * x + c[1] * s[0] + c[2] * s[1] - c[3] * s[2] - c[4] * s[3];
            s[1] = s[0]; s[0] = x; s[3] = s[2]; s[2] = y;
            x = y;
        }
        return x;
    }

    private void build(int[] d, int rate, int channels) {
        this.rate = rate;
        this.channels = channels;
        built = d;
        int n = 0;
        // Bands past what the rate can carry are left out
        for (int hz : HZ) if (hz < rate * 0.45) n++;
        coef = new double[n][];
        state = new double[n * channels][4];
        int most = 0;
        for (int i = 0; i < n; i++) {
            coef[i] = peaking(HZ[i], d[i], rate);
            most = Math.max(most, d[i]);
        }
        // Room for the boost, so loud sound isn't clipped by it
        preamp = Math.pow(10, -most / 20.0);
    }

    /** b0, b1, b2, a1, a2, divided by a0: a peaking filter, the Audio EQ Cookbook's. */
    static double[] peaking(double hz, double gainDb, double rate) {
        double a = Math.pow(10, gainDb / 40), w = 2 * Math.PI * hz / rate, alpha = Math.sin(w) / (2 * Q), cos = Math.cos(w);
        double a0 = 1 + alpha / a;
        return new double[]{(1 + alpha * a) / a0, -2 * cos / a0, (1 - alpha * a) / a0, -2 * cos / a0, (1 - alpha / a) / a0};
    }
}
