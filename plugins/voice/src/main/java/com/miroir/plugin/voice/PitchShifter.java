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

    /** The search looks at every COARSE-th place and sample first, then at each one near the best. */
    static final int COARSE = 4;

    private final int channels, jump, fade, match, period, size;
    private final float[] ring;
    /** The channels added up, alongside the ring, for the search */
    private final float[] mono;
    /** The search's places, oldest last, and the sound at the tap: no wrapping in its loops */
    private final float[] near, here;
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
        mono = new float[size];
        near = new float[period + match + 1];
        here = new float[match];
    }

    /** {@code frames} interleaved frames, changed in place. */
    void process(float[] pcm, int frames, double ratio) {
        double step = ratio - 1;
        // The tap stays between low and high; the faded one never reads past the ring
        double low = fade * Math.abs(step) + 2, high = low + jump;
        if (delay < 0) delay = step > 0 ? high : low;
        final int channels = this.channels, size = this.size;
        final float[] ring = this.ring;
        for (int f = 0; f < frames; f++) {
            int base = f * channels, at = w * channels;
            float sum = 0;
            for (int ch = 0; ch < channels; ch++) {
                float x = pcm[base + ch];
                ring[at + ch] = x;
                sum += x;
            }
            mono[w] = sum;
            if (fading == 0 && (step > 0 ? delay < low : delay > high)) splice(step > 0);
            // The tap is never negative: a cast is its floor
            int i = (int) delay;
            float frac = (float) (delay - i);
            int a = w - i;
            if (a < 0) a += size;
            int b = a == 0 ? size - 1 : a - 1;
            a *= channels;
            b *= channels;
            if (fading > 0) {
                float t = fading / (float) fade;
                int io = (int) old;
                float fo = (float) (old - io);
                int c = w - io;
                if (c < 0) c += size;
                int d = c == 0 ? size - 1 : c - 1;
                c *= channels;
                d *= channels;
                for (int ch = 0; ch < channels; ch++) {
                    float x = ring[a + ch], y = ring[c + ch];
                    float now = x + (ring[b + ch] - x) * frac, was = y + (ring[d + ch] - y) * fo;
                    pcm[base + ch] = now * (1 - t) + was * t;
                }
                old -= step;
                fading--;
            } else {
                for (int ch = 0; ch < channels; ch++) {
                    float x = ring[a + ch];
                    pcm[base + ch] = x + (ring[b + ch] - x) * frac;
                }
            }
            delay -= step;
            if (++w == size) w = 0;
        }
    }

    /**
     * About a jump away (back for a higher pitch, forward for a lower one), within a period of
     * it: where the last few ms look most like those at the tap now. At most about
     * (period / COARSE) * (match / COARSE) + (2 * COARSE + 1) * match products, every splice.
     */
    private void splice(boolean up) {
        int from = up ? (int) Math.ceil(delay + jump - period) : (int) Math.floor(delay - jump);
        int tap = (int) delay;
        // Unwrapped: near[t] is from + t frames back, here[j] tap + j
        for (int t = 0; t < near.length; t++) near[t] = monoAt(from + t);
        for (int j = 0; j < match; j++) here[j] = monoAt(tap + j);
        int first = Math.max(0, -from), last = Math.min(period, size - match - 3 - from);
        int best = Math.max(first, Math.min(last, 0));
        if (first <= last) {
            int coarse = best(first, last, COARSE);
            best = best(Math.max(first, coarse - COARSE + 1), Math.min(last, coarse + COARSE - 1), 1);
        }
        old = delay;
        // The same fraction of a frame as before, so the tone doesn't move by part of one
        delay = from + best + (delay - Math.floor(delay));
        fading = fade;
    }

    /** The place from {@code first} to {@code last} that matches best, every {@code every}th place and sample. */
    private int best(int first, int last, int every) {
        double bestScore = -Double.MAX_VALUE;
        int best = first;
        for (int k = first; k <= last; k += every) {
            float dot = 0, energy = 1e-9f;
            for (int j = 0; j < match; j += every) {
                float b = near[k + j];
                dot += here[j] * b;
                energy += b * b;
            }
            double score = dot / Math.sqrt(energy);
            if (score > bestScore) {
                bestScore = score;
                best = k;
            }
        }
        return best;
    }

    /** The channels added up, {@code d} frames before the newest; 0 outside the ring. */
    private float monoAt(int d) {
        if (d < 0 || d >= size) return 0;
        int i = w - d;
        return mono[i < 0 ? i + size : i];
    }
}
