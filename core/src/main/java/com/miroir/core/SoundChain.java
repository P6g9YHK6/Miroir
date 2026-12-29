package com.miroir.core;

import java.util.List;

/** The audio composer's chain over a block of sound, the phone's sound coming in at the source's place. */
public final class SoundChain {
    private SoundChain() {}

    /**
     * Runs the steps that are on over {@code bytes} of {@code pcm}, which holds the phone's sound.
     * With a step on above the source, that sound waits in {@code spare} (as long as {@code pcm}),
     * the steps above it start from silence, and it's added in at the source. With none, it's the
     * chain as it always ran, with no copy.
     */
    public static void run(List<Composer.Entry<AudioStep>> chain, byte[] pcm, int bytes, byte[] spare, int encoding, int rate, int channels) {
        int n = chain.size(), src = 0;
        boolean above = false;
        while (src < n && !chain.get(src).source()) above |= chain.get(src++).on;
        if (src == n) above = false;
        if (above) {
            System.arraycopy(pcm, 0, spare, 0, bytes);
            SoundMix.silence(pcm, bytes, encoding);
        }
        for (int i = 0; i < n; i++) {
            Composer.Entry<AudioStep> e = chain.get(i);
            if (i == src && above) SoundMix.add(pcm, spare, bytes, encoding);
            else if (e.on) e.step.process(pcm, bytes, encoding, rate, channels);
        }
    }
}
