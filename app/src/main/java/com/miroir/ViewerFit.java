package com.miroir;

import java.util.HashMap;
import java.util.Map;

/**
 * "Fit the largest viewer": the share of the screen the largest open MJPEG stream shows it at.
 * Pages say how big they draw the picture; a stream that doesn't (VLC, Home Assistant, a page
 * gone quiet) needs all of it. Grows at once, shrinks only once the need has held still a while.
 */
final class ViewerFit {
    static final long FRESH_MS  = 7000;
    static final long SHRINK_MS = 5000;
    static final int  FLOOR = 10, STEP = 5, MAX_VIEWS = 64;

    /** A page's need in percent, and when it said so. */
    private final Map<String, long[]> needs = new HashMap<>();
    /** Each open stream, with the page it belongs to, or "" when it didn't say. */
    private final Map<Object, String> streams = new HashMap<>();
    private int applied = 100, waiting = -1;
    private long waitingSince;

    /** A page draws frames of nw x nh, made at {@code percent}, {@code ratio} times as big. */
    synchronized void need(String view, int percent, double ratio, long now) {
        if (!ok(view) || !(ratio > 0)) return;
        // Within 2%, the same: rounding up would otherwise creep a step at a time
        int p = (int) Math.ceil((percent * ratio - 2) / STEP) * STEP;
        keep(view, Math.max(FLOOR, Math.min(100, p)), now);
    }

    /** A page wants the whole picture for now, to save it. */
    synchronized void full(String view, long now) { if (ok(view)) keep(view, 100, now); }

    private void keep(String view, int p, long now) {
        if (!needs.containsKey(view) && needs.size() >= MAX_VIEWS) {
            for (java.util.Iterator<long[]> i = needs.values().iterator(); i.hasNext(); ) if (now - i.next()[1] > FRESH_MS) i.remove();
            if (needs.size() >= MAX_VIEWS) return;
        }
        needs.put(view, new long[]{p, now});
    }

    synchronized void opened(Object stream, String view) { streams.put(stream, ok(view) ? view : ""); }

    /** A page's need outlives its stream: one that reconnects keeps its size. */
    synchronized void closed(Object stream) { streams.remove(stream); }

    /** The share to capture now, never above {@code set}. */
    synchronized int percent(int set, long now) {
        int want = 0;
        for (String view : streams.values()) {
            long[] n = view.isEmpty() ? null : needs.get(view);
            want = Math.max(want, n != null && now - n[1] <= FRESH_MS ? (int) n[0] : 100);
        }
        if (want == 0) want = 100;
        if (want >= applied) {
            applied = want;
            waiting = -1;
        } else if (want != waiting) {
            waiting = want;
            waitingSince = now;
        } else if (now - waitingSince >= SHRINK_MS) {
            applied = want;
            waiting = -1;
        }
        return Math.min(set, applied);
    }

    synchronized void reset() {
        needs.clear();
        applied = 100;
        waiting = -1;
    }

    private static boolean ok(String view) { return view != null && view.matches("[A-Za-z0-9]{1,16}"); }
}
