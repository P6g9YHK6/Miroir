package com.miroir.core;


import java.util.ArrayList;
import java.util.List;

/**
 * Sound packets gathered into MP4 fragments for {@code /live.mp4}, about {@link #FRAGMENT_MS}
 * at a time: one fragment per packet would cost a box header every 20 ms.
 */
public final class LiveSound {

    public static final int FRAGMENT_MS = 60;
    /** Further than this from where the gathered packets end, a packet starts a fragment of its own. */
    private static final long GAP_US = 20_000;
    /**
     * Gathered this long before the packet that follows: left from a viewer gone since. Sent, it
     * would open the next viewer's stream that far in the past, and its player stays that late.
     */
    private static final long STALE_US = 1_000_000;

    public interface Out { void fragment(byte[] fragment); }

    /** What the encoder said its sound is, and the same as an MP4 track. */
    public final SoundTrack track;
    public final Fmp4Muxer.Sound sound;
    private final Out out;
    private final List<byte[]> packets = new ArrayList<>();
    private int[] samples = new int[8];
    private long firstUs;
    private long total;

    public LiveSound(SoundTrack track, Fmp4Muxer.Sound sound, Out out) {
        this.track = track;
        this.sound = sound;
        this.out = out;
    }

    /** {@code packet} holds {@code count} samples, recorded from {@code ptsUs} on; it's kept as is. */
    public synchronized void add(byte[] packet, int count, long ptsUs) {
        if (!packets.isEmpty() && ptsUs - endUs() > STALE_US) packets.clear();
        if (!packets.isEmpty() && Math.abs(ptsUs - endUs()) > GAP_US) flush();
        if (packets.isEmpty()) {
            firstUs = ptsUs;
            total = 0;
        }
        if (packets.size() == samples.length) samples = java.util.Arrays.copyOf(samples, samples.length * 2);
        samples[packets.size()] = count;
        packets.add(packet);
        total += count;
        if (total * 1000 >= (long) sound.rate * FRAGMENT_MS) flush();
    }

    private long endUs() { return firstUs + total * 1_000_000L / sound.rate; }

    private void flush() {
        if (packets.isEmpty()) return;
        out.fragment(sound.fragment(packets, samples, firstUs));
        packets.clear();
    }
}
