package com.miroir.core;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ComposerTest {
    static final class Kind implements VideoMod {
        final String id;
        Kind(String id) { this.id = id; }
        @Override public String id() { return id; }
        @Override public VideoStep step() {
            return new VideoStep() {
                String v = "";
                @Override public String value() { return v; }
                @Override public void set(String value) { v = value; }
                @Override public String summary(Context c) { return v; }
                @Override public boolean flipX() { return id.equals("flip"); }
            };
        }
    }

    private final Kind stamp = new Kind("stamp"), flip = new Kind("flip");
    private Composer<VideoStep> composer() { return new Composer<>(Arrays.<ModKind<VideoStep>>asList(stamp, flip)); }

    @Test
    public void takesAnyKindManyTimesInAnyOrder() {
        Composer<VideoStep> c = composer();
        c.load("[{\"kind\":\"stamp\",\"set\":\"br\"},{\"kind\":\"flip\",\"on\":false},{\"kind\":\"stamp\",\"set\":\"tl Door\"}]");
        // The source first, where a chain without one has it
        assertEquals(4, c.size());
        assertTrue(c.get(0).source());
        assertEquals("br", c.get(1).step.value());
        assertFalse(c.get(2).on);
        assertEquals("tl Door", c.get(3).step.value());
        assertNotSame(c.get(1).step, c.get(3).step);
        // Saved and read back, the same chain
        Composer<VideoStep> d = composer();
        d.load(c.save());
        assertEquals(c.save(), d.save());
    }

    @Test
    public void leavesOutKindsTheBuildHasNot() {
        Composer<VideoStep> c = composer();
        c.load("[{\"kind\":\"eq\"},{\"kind\":\"flip\"}]");
        assertEquals(Arrays.asList("source", "flip"), ids(c));
        c.load("not json");
        assertEquals(2, c.size());
    }

    @Test
    public void keepsItsStepsWhenLoadedAgain() {
        Composer<VideoStep> c = composer();
        c.load("[{\"kind\":\"stamp\"},{\"kind\":\"flip\"}]");
        VideoStep s = c.get(1).step;
        c.load("[{\"kind\":\"flip\"},{\"kind\":\"stamp\",\"set\":\"tr\"}]");
        assertSame(s, c.get(2).step);
        assertEquals("tr", s.value());
    }

    @Test
    public void movesDuplicatesAndRemoves() {
        Composer<VideoStep> c = composer();
        c.add(flip);
        c.add(stamp);
        c.get(2).step.set("br");
        c.move(2, 1);
        assertEquals("stamp", c.get(1).kind.id());
        c.duplicate(1);
        assertEquals("br", c.get(2).step.value());
        assertNotSame(c.get(1).step, c.get(2).step);
        c.remove(1);
        assertEquals(Arrays.asList("source", "stamp", "flip"), ids(c));
        c.on(2, false);
        assertFalse(c.get(2).on);
        assertEquals(1, c.on().size());
        // The source stays, on, and one
        c.remove(0);
        c.on(0, false);
        c.duplicate(0);
        assertEquals(Arrays.asList("source", "stamp", "flip"), ids(c));
        assertTrue(c.get(0).on);
    }

    @Test
    public void flipsTwiceIsNoFlip() {
        Composer<VideoStep> c = composer();
        c.add(flip);
        c.add(stamp);
        assertTrue(Composer.flips(c.on())[0]);
        c.add(flip);
        assertFalse(Composer.flips(c.on())[0]);
    }

    /** A turn is a swap and a flip: two quarter turns are upside down, unswapped. */
    @Test
    public void quarterTurnsAddUp() {
        VideoStep quarter = new VideoStep() {
            @Override public String value() { return ""; }
            @Override public void set(String value) {}
            @Override public String summary(android.content.Context c) { return ""; }
            @Override public int turn() { return 90; }
        };
        assertArrayEquals(new boolean[]{true, false, true}, Composer.flips(Arrays.asList(quarter)));
        assertArrayEquals(new boolean[]{true, true, false}, Composer.flips(Arrays.asList(quarter, quarter)));
        assertArrayEquals(new boolean[]{false, true, true}, Composer.flips(Arrays.asList(quarter, quarter, quarter)));
        assertArrayEquals(new boolean[]{false, false, false}, Composer.flips(Arrays.asList(quarter, quarter, quarter, quarter)));
    }

    @Test
    public void turnsAKindOnOrOffAsOneSwitch() {
        Composer<VideoStep> c = composer();
        assertTrue(c.turn("stamp", true, null));
        assertEquals(2, c.size());
        assertFalse(c.turn("stamp", true, null));
        c.add(stamp);
        assertTrue(c.turn("stamp", false, null));
        assertFalse(c.anyOn());
        // On again: the first one, set as asked; the second stays off
        c.turn("stamp", true, "tr");
        assertTrue(c.get(1).on);
        assertEquals("tr", c.get(1).step.value());
        assertFalse(c.get(2).on);
        assertFalse(c.turn("nothing", true, null));
    }

    /** The source is a step: kept where it was moved, left out of the JSON where it's first. */
    @Test
    public void theSourceMovesLikeAStep() {
        Composer<VideoStep> c = composer();
        c.load("[{\"kind\":\"stamp\",\"set\":\"bl\"},{\"kind\":\"flip\"}]");
        assertEquals("[{\"kind\":\"stamp\",\"on\":true,\"set\":\"bl\"},{\"kind\":\"flip\",\"on\":true,\"set\":\"\"}]", c.save());
        assertEquals(0, Composer.above(c.on()));
        assertEquals(1, c.top());
        c.move(0, 1);
        assertEquals(Arrays.asList("stamp", "source", "flip"), ids(c));
        assertEquals("[{\"kind\":\"stamp\",\"on\":true,\"set\":\"bl\"},{\"kind\":\"source\"},{\"kind\":\"flip\",\"on\":true,\"set\":\"\"}]", c.save());
        assertEquals("stamp bl, source, flip", c.describe());
        // Above the source, the stamp is covered: it shows nowhere
        assertEquals(2, c.on().size());
        assertEquals(1, Composer.above(c.on()));
        assertEquals(1, c.fromSource().size());
        assertSame(c.get(2).step, c.fromSource().get(0));
        assertEquals(2, c.top());
        // Read back, and a second source left out
        Composer<VideoStep> d = composer();
        d.load("[{\"kind\":\"stamp\"},{\"kind\":\"source\"},{\"kind\":\"flip\"},{\"kind\":\"source\"}]");
        assertEquals(Arrays.asList("stamp", "source", "flip"), ids(d));
        // An off step above it alone: nothing shows
        d.on(0, false);
        assertEquals("flip", d.describe());
        assertEquals(0, Composer.above(d.on()));
    }

    private static List<String> ids(Composer<VideoStep> c) {
        List<String> out = new java.util.ArrayList<>();
        for (Composer.Entry<VideoStep> e : c.chain()) out.add(e.kind.id());
        return out;
    }
}
