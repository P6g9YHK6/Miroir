package com.miroir.gray;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GrayLookTest {
    @Test
    public void onOnlyWhenTrue() {
        GrayLook g = new GrayLook();
        g.set("true");
        assertTrue(g.on() && g.gray());
        g.set("1");
        assertFalse(g.gray());
        g.set(null);
        assertFalse(g.on());
    }
}
