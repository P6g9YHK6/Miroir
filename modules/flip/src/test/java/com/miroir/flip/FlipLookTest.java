package com.miroir.flip;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FlipLookTest {
    @Test
    public void eachSettingFlipsOneWay() {
        FlipLook f = new FlipLook();
        assertFalse(f.on());
        f.set("horizontal");
        assertTrue(f.on() && f.flipX() && !f.flipY());
        f.set("vertical");
        assertTrue(f.flipY() && !f.flipX());
        // An unknown value is no flip, not the last one
        f.set("sideways");
        assertFalse(f.on() || f.flipX() || f.flipY());
    }
}
