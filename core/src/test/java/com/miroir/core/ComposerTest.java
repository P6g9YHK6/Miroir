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
        assertEquals(3, c.size());
        assertEquals("br", c.get(0).step.value());
        assertFalse(c.get(1).on);
        assertEquals("tl Door", c.get(2).step.value());
        assertNotSame(c.get(0).step, c.get(2).step);
        // Saved and read back, the same chain
        Composer<VideoStep> d = composer();
        d.load(c.save());
        assertEquals(c.save(), d.save());
    }

    @Test
    public void leavesOutKindsTheBuildHasNot() {
        Composer<VideoStep> c = composer();
        c.load("[{\"kind\":\"eq\"},{\"kind\":\"flip\"}]");
        assertEquals(1, c.size());
        c.load("not json");
        assertEquals(1, c.size());
    }

    @Test
    public void keepsItsStepsWhenLoadedAgain() {
        Composer<VideoStep> c = composer();
        c.load("[{\"kind\":\"stamp\"},{\"kind\":\"flip\"}]");
        VideoStep s = c.get(0).step;
        c.load("[{\"kind\":\"flip\"},{\"kind\":\"stamp\",\"set\":\"tr\"}]");
        assertSame(s, c.get(1).step);
        assertEquals("tr", s.value());
    }

    @Test
    public void movesDuplicatesAndRemoves() {
        Composer<VideoStep> c = composer();
        c.add(flip);
        c.add(stamp);
        c.get(1).step.set("br");
        c.move(1, 0);
        assertEquals("stamp", c.get(0).kind.id());
        c.duplicate(0);
        assertEquals("br", c.get(1).step.value());
        assertNotSame(c.get(0).step, c.get(1).step);
        c.remove(0);
        assertEquals(Arrays.asList("stamp", "flip"), ids(c));
        c.on(1, false);
        assertFalse(c.get(1).on);
        assertEquals(1, c.on().size());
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
        assertEquals(1, c.size());
        assertFalse(c.turn("stamp", true, null));
        c.add(stamp);
        assertTrue(c.turn("stamp", false, null));
        assertFalse(c.anyOn());
        // On again: the first one, set as asked; the second stays off
        c.turn("stamp", true, "tr");
        assertTrue(c.get(0).on);
        assertEquals("tr", c.get(0).step.value());
        assertFalse(c.get(1).on);
        assertFalse(c.turn("nothing", true, null));
    }

    private static List<String> ids(Composer<VideoStep> c) {
        List<String> out = new java.util.ArrayList<>();
        for (Composer.Entry<VideoStep> e : c.chain()) out.add(e.kind.id());
        return out;
    }
}
