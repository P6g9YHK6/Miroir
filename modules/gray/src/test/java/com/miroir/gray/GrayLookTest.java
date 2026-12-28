package com.miroir.gray;

import com.miroir.core.VideoStep;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GrayLookTest {
    @Test
    public void grayAndNothingElse() {
        VideoStep g = new GrayLook().step();
        g.set("anything");
        assertTrue(g.gray());
        assertFalse(g.flipX() || g.flipY() || g.draws());
        assertEquals("", g.value());
    }
}
