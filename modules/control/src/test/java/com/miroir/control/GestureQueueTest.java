package com.miroir.control;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static com.miroir.control.InputBackend.DOWN;
import static com.miroir.control.InputBackend.MOVE;
import static com.miroir.control.InputBackend.UP;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class GestureQueueTest {

    private final GestureQueue q = new GestureQueue();

    @Test
    public void quickTapIsOneStep() {
        q.add(DOWN, 1, 5, 6, 100);
        q.add(UP, 1, 5, 6, 180);
        List<GestureQueue.Stroke> step = q.next();
        assertEquals(1, step.size());
        assertTrue(step.get(0).starts && step.get(0).ends);
        assertEquals(Arrays.asList(5f, 6f), step.get(0).points);
        assertEquals(80, step.get(0).lastMs - step.get(0).firstMs);
        assertTrue(q.isIdle());
        assertNull(q.next());
    }

    @Test
    public void dragContinuesFromWhereTheLastStepEnded() {
        q.add(DOWN, 1, 0, 0, 0);
        assertFalse(q.next().get(0).ends);
        assertNull("nothing new", q.next());
        q.add(MOVE, 1, 1, 1, 10);
        q.add(MOVE, 1, 2, 2, 20);
        assertEquals(Arrays.asList(0f, 0f, 1f, 1f, 2f, 2f), q.next().get(0).points);
        q.add(UP, 1, 2, 2, 30);
        GestureQueue.Stroke last = q.next().get(0);
        assertEquals(Arrays.asList(2f, 2f), last.points);
        assertTrue(last.ends);
        assertTrue(q.isIdle());
    }

    @Test
    public void everyFingerStillDownIsInEachStep() {
        q.add(DOWN, 1, 0, 0, 0);
        q.next();
        q.add(DOWN, 2, 9, 9, 5);
        assertEquals(2, q.next().size());
        q.add(MOVE, 2, 8, 8, 10);
        List<GestureQueue.Stroke> step = q.next();
        assertEquals(2, step.size());
        assertEquals(Arrays.asList(0f, 0f), step.get(0).points);
    }

    @Test
    public void doubleTapStaysTwoTaps() {
        q.add(DOWN, 1, 5, 5, 0);
        q.add(UP, 1, 5, 5, 10);
        q.add(DOWN, 1, 5, 5, 20);
        q.add(UP, 1, 5, 5, 30);
        assertEquals(1, q.next().size());
        GestureQueue.Stroke second = q.next().get(0);
        assertTrue(second.starts && second.ends);
        assertNull(q.next());
    }

    @Test
    public void movesOfACancelledFingerAreIgnored() {
        q.add(DOWN, 1, 5, 5, 0);
        q.next();
        q.clear();
        q.add(MOVE, 1, 6, 6, 10);
        q.add(UP, 1, 6, 6, 20);
        assertNull(q.next());
        assertTrue(q.isIdle());
    }
}
