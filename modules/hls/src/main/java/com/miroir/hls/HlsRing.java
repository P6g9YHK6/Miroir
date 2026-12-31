package com.miroir.hls;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The last few segments of the live stream, each a run of fMP4 fragments from a keyframe on, and
 * the playlist listing them (RFC 8216). Only about {@link #HELD_US} of stream stays in memory.
 */
final class HlsRing {
    /** EXT-X-TARGETDURATION: the encoder sends a keyframe every 2 s */
    static final int TARGET_S = 2;
    /** A keyframe sooner than this goes on in the same segment */
    static final long MIN_US = 1_000_000;
    /** Still no keyframe by then: one is asked for, so the segment stays under 2.5 s */
    static final long ASK_KEY_US = 2_200_000;
    /** The playlist lists at least three target durations (RFC 8216, 6.2.2) */
    static final long LISTED_US = 3L * TARGET_S * 1_000_000;
    /** Segments that left the playlist stay that much longer, for players that still read it */
    static final long HELD_US = 2 * LISTED_US + TARGET_S * 1_000_000L;
    static final int MAX_SEGMENTS = 16;

    static final class Segment {
        final long number;
        /** Its run: a new one starts after a gap, a new encoder or a new sound track */
        final int run;
        final byte[] init, data;
        final long durationUs;

        Segment(long number, int run, byte[] init, byte[] data, long durationUs) {
            this.number = number;
            this.run = run;
            this.init = init;
            this.data = data;
            this.durationUs = durationUs;
        }
    }

    private final ArrayDeque<Segment> done = new ArrayDeque<>();
    private ByteArrayOutputStream open;
    private long openStartUs, openEndUs;
    private boolean asked;
    private long next;
    private int run;
    private boolean newRun, anySegment;
    private byte[] init;
    /** When the open segment last got a frame (System.nanoTime) */
    private long lastFrameNs;
    /** A screen this long without a frame is still: the first segment ends without its next keyframe */
    static final long STILL_MS = 1000;

    /** From the next keyframe on, a new run with {@code init} as its initialization section. */
    synchronized void restart(byte[] init) {
        finish();
        this.init = init;
        newRun = true;
    }

    /** Forgets every segment: nobody watches. The next one starts a new run. */
    synchronized void clear() {
        done.clear();
        open = null;
        newRun = true;
    }

    /**
     * One frame's fragment, {@code durationUs} long from {@code ptsUs}. Returns true when a
     * keyframe should be asked for.
     */
    synchronized boolean video(byte[] fragment, long ptsUs, long durationUs, boolean key) {
        if (init == null) return false;
        if (key && (open == null || newRun || openEndUs - openStartUs >= MIN_US)) {
            finish();
            if (newRun) {
                if (anySegment) run++;
                newRun = false;
            }
            open = new ByteArrayOutputStream(64 * 1024);
            openStartUs = openEndUs = ptsUs;
            asked = false;
        }
        if (open == null) return false;
        open.write(fragment, 0, fragment.length);
        openEndUs = Math.max(openEndUs, ptsUs + durationUs);
        lastFrameNs = System.nanoTime();
        if (!asked && openEndUs - openStartUs >= ASK_KEY_US) {
            asked = true;
            return true;
        }
        return false;
    }

    /**
     * A keyframe came from the encoder: what came before is all in, as the frame delay passes a
     * frame on only when the next arrives. The open segment ends now rather than when the keyframe
     * itself is passed on, which on a still screen is one more frame (seconds) later.
     */
    synchronized void keyArrived() {
        if (open != null && !newRun && openEndUs - openStartUs >= MIN_US) finish();
    }

    /** A sound fragment goes into the segment being made; none before the first keyframe. */
    synchronized void sound(byte[] fragment) {
        if (open != null) open.write(fragment, 0, fragment.length);
    }

    private void finish() {
        if (open == null) return;
        done.add(new Segment(next++, run, init, open.toByteArray(), Math.max(1, openEndUs - openStartUs)));
        anySegment = true;
        open = null;
        // Oldest out once past what's listed and held a while after
        long total = 0;
        for (Segment s : done) total += s.durationUs;
        while (done.size() > 1 && (done.size() > MAX_SEGMENTS || total - done.peekFirst().durationUs >= HELD_US)) {
            total -= done.removeFirst().durationUs;
        }
        notifyAll();
    }

    synchronized int segments() { return done.size(); }

    /**
     * Waits up to {@code ms} for a first segment; whether there is one. A still screen sends almost
     * no frames, so the keyframe that would end the open segment may be far off: once it holds a
     * second and no frame came for {@link #STILL_MS}, it ends here.
     */
    synchronized boolean await(long ms) throws InterruptedException {
        long end = System.nanoTime() + ms * 1_000_000;
        while (done.isEmpty()) {
            if (open != null && !newRun && openEndUs - openStartUs >= MIN_US
                    && System.nanoTime() - lastFrameNs >= STILL_MS * 1_000_000) {
                finish();
                break;
            }
            long left = (end - System.nanoTime()) / 1_000_000;
            if (left <= 0) return false;
            wait(Math.min(left, 200));
        }
        return true;
    }

    synchronized Segment segment(long number) {
        for (Segment s : done) if (s.number == number) return s;
        return null;
    }

    /** The initialization section of {@code run}, while a segment of it is held. */
    synchronized byte[] init(int run) {
        for (Segment s : done) if (s.run == run) return s.init;
        return null;
    }

    /** The newest segments that make three target durations, oldest first. */
    private List<Segment> listed() {
        List<Segment> all = new ArrayList<>(done);
        int from = all.size();
        long total = 0;
        while (from > 0 && total < LISTED_US) total += all.get(--from).durationUs;
        return all.subList(from, all.size());
    }

    /** The live playlist; {@code query} goes on each address (the PIN), or "". */
    synchronized String playlist(String query) {
        String q = query.isEmpty() ? "" : "&" + query;
        List<Segment> list = listed();
        StringBuilder b = new StringBuilder(512);
        b.append("#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-TARGETDURATION:").append(TARGET_S).append('\n');
        if (!list.isEmpty()) {
            b.append("#EXT-X-MEDIA-SEQUENCE:").append(list.get(0).number).append('\n');
            // Runs only count up, one per break: the first listed one's is the breaks before it
            b.append("#EXT-X-DISCONTINUITY-SEQUENCE:").append(list.get(0).run).append('\n');
        }
        b.append("#EXT-X-INDEPENDENT-SEGMENTS\n");
        Segment prev = null;
        for (Segment s : list) {
            if (prev == null || prev.run != s.run) {
                if (prev != null) b.append("#EXT-X-DISCONTINUITY\n");
                b.append("#EXT-X-MAP:URI=\"live-init.mp4?run=").append(s.run).append(q).append("\"\n");
            }
            b.append(String.format(Locale.ROOT, "#EXTINF:%.3f,\n", s.durationUs / 1e6));
            b.append("live.m4s?n=").append(s.number).append(q).append('\n');
            prev = s;
        }
        return b.toString();
    }
}
