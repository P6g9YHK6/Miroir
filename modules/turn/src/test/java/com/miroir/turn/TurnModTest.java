package com.miroir.turn;

import com.miroir.core.VideoStep;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class TurnModTest {
    @Test
    public void turnsAsSet() {
        VideoStep t = new TurnMod().step();
        assertEquals(90, t.turn());
        t.set("270");
        assertEquals(270, t.turn());
        assertEquals(2, t.picked());
        // An unknown value is the default, a quarter clockwise
        t.set("45");
        assertEquals("90", t.value());
        t.pick(1);
        assertEquals("180", t.value());
        assertFalse(t.draws());
        assertEquals(null, t.crop());
    }
}
