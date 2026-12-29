package com.miroir.plugin.voice;

/**
 * Moves the pitch by a ratio, at the same speed. One tap reads a delay line faster or slower
 * than it's written, which moves every frequency by the ratio exactly. When the tap drifts too
 * far it jumps back about {@link #JUMP_MS}, to where the sound looks most like where it was
 * (so a tone keeps its phase), and fades over {@link #FADE_MS}. It holds the sound back by up to
 * about twice {@link #JUMP_MS}.
 */
final class PitchShifter {
    static final int JUMP_MS = 30, FADE_MS = 10, MATCH_MS = 5, LONGEST_PERIOD_MS = 20;

    private final int channels, jump, fade, match, period, size;
    private final float[] ring;
    private int w;
    /** The tap, in frames behind the newest; the one it leaves while it fades */
    private double delay = -1, old;
    private int fading;

    PitchShifter(int rate, int channels) {
        this.channels = channels;
        jump = Math.max(8, rate * JUMP_MS / 1000);
        fade = Math.max(2, rate * FADE_MS / 1000);
        match = Math.max(4, rate * MATCH_MS / 1000);
        period = Math.max(4, rate * LONGEST_PERIOD_MS / 1000);
        size = 3 * jump + fade + match + period + 8;
        ring = new float[size * channels];
    }

    /** {@code frames} interleaved frames, changed in place. */
    void process(float[] pcm, int frames, double ratio) {
        double step = ratio - 1;
        // The tap stays between low and high; the faded one never reads past the ring
        double low = fade * Math.abs(step) + 2, high = low + jump;
        if (delay < 0) delay = step > 0 ? high : low;
        for (int f = 0; f < frames; f++) {
            int base = f * channels;
            System.arraycopy(pcm, base, ring, w * channels, channels);
            if (fading == 0 && (step > 0 ? delay < low : delay > high)) splice(step > 0);
            float t = fading > 0 ? fading / (float) fade : 0;
            for (int ch = 0; ch < channels; ch++) {
                float y = read(delay, ch);
                if (fading > 0) y = y * (1 - t) + read(old, ch) * t;
                pcm[base + ch] = y;
            }
            delay -= step;
            if (fading > 0) {
                old -= step;
                fading--;
            }
            w = (w + 1) % size;
        }
    }

    /**
     * About a jump away (back for a higher pitch, forward for a lower one), within a period of
     * it: where the last few ms look most like those at the tap now.
     */
    private void splice(boolean up) {
        int from = up ? (int) Math.ceil(delay + jump - period) : (int) Math.floor(delay - jump);
        double bestScore = -Double.MAX_VALUE;
        int best = from;
        for (int k = 0; k <= period; k++) {
            int d = from + k;
            if (d < 0 || d + match + 2 >= size) continue;
            double dot = 0, energy = 1e-9;
            for (int j = 0; j < match; j++) {
                float a = mono(delay + j), b = mono(d + j);
                dot += a * b;
                energy += b * b;
            }
            double score = dot / Math.sqrt(energy);
            if (score > bestScore) {
                bestScore = score;
                best = d;
            }
        }
        old = delay;
        // The same fraction of a frame as before, so the tone doesn't move by part of one
        delay = best + (delay - Math.floor(delay));
        fading = fade;
    }

    private float mono(double d) {
        float s = 0;
        for (int ch = 0; ch < channels; ch++) s += read(d, ch);
        return s;
    }

    /** {@code d} frames before the newest, between two frames by a straight line. */
    private float read(double d, int ch) {
        int i = (int) Math.floor(d);
        float frac = (float) (d - i);
        int a = ((w - i) % size + size) % size, b = ((w - i - 1) % size + size) % size;
        float x = ring[a * channels + ch], y = ring[b * channels + ch];
        return x + (y - x) * frac;
    }
}
