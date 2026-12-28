package com.miroir.control;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a live stream of finger events into the steps Android accepts for injected gestures:
 * only one runs at a time, and each has to carry on every finger that is still down. Events
 * that arrive while a step runs are merged into the next one.
 */
final class GestureQueue {

    /** One finger's part of a step. */
    static final class Stroke {
        final int pointer;
        /** x, y pairs; the first is where the finger already is, or lands. */
        final List<Float> points = new ArrayList<>();
        boolean starts, ends;
        long firstMs, lastMs;
        Stroke(int pointer) { this.pointer = pointer; }
    }

    private static final class Event {
        final int action, pointer;
        final float x, y;
        final long timeMs;
        Event(int action, int pointer, float x, float y, long timeMs) {
            this.action = action; this.pointer = pointer; this.x = x; this.y = y; this.timeMs = timeMs;
        }
    }

    static final int MAX_FINGERS = 10;

    private final ArrayDeque<Event> events = new ArrayDeque<>();
    private final Map<Integer, float[]> down = new LinkedHashMap<>();

    void add(int action, int pointer, float x, float y, long timeMs) {
        events.add(new Event(action, pointer, x, y, timeMs));
    }

    boolean isIdle() { return events.isEmpty() && down.isEmpty(); }

    void clear() { events.clear(); down.clear(); }

    /** The next step, with every finger that is down, or null when nothing changed. */
    List<Stroke> next() {
        Map<Integer, Stroke> step = new LinkedHashMap<>();
        for (Map.Entry<Integer, float[]> e : down.entrySet()) {
            Stroke s = new Stroke(e.getKey());
            s.points.add(e.getValue()[0]);
            s.points.add(e.getValue()[1]);
            step.put(e.getKey(), s);
        }
        boolean changed = false, lifted = false;
        while (!events.isEmpty()) {
            Event e = events.peek();
            Stroke s = step.get(e.pointer);
            if (e.action == InputBackend.DOWN) {
                // A finger that lands after another lifted belongs to the next step
                if (lifted) break;
                events.poll();
                if (s != null || step.size() >= MAX_FINGERS) continue;
                s = new Stroke(e.pointer);
                s.starts = true;
                s.firstMs = e.timeMs;
                step.put(e.pointer, s);
                s.points.add(e.x);
                s.points.add(e.y);
            } else {
                events.poll();
                // Its finger isn't down: lifted already, or the gesture was cancelled
                if (s == null || s.ends) continue;
                int n = s.points.size();
                if (s.points.get(n - 2) != e.x || s.points.get(n - 1) != e.y) {
                    s.points.add(e.x);
                    s.points.add(e.y);
                }
                if (e.action != InputBackend.MOVE) lifted = s.ends = true;
                if (s.firstMs == 0) s.firstMs = e.timeMs;
            }
            s.lastMs = e.timeMs;
            changed = true;
        }
        if (!changed) return null;
        for (Stroke s : step.values()) {
            int n = s.points.size();
            if (s.ends) down.remove(s.pointer);
            else down.put(s.pointer, new float[]{s.points.get(n - 2), s.points.get(n - 1)});
        }
        return new ArrayList<>(step.values());
    }
}
