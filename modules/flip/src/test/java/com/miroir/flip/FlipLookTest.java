package com.miroir.flip;

import com.miroir.core.VideoStep;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FlipLookTest {
    @Test
    public void eachSettingFlipsOneWay() {
        VideoStep f = new FlipLook().step();
        assertTrue(f.flipX() && !f.flipY());
        f.set("vertical");
        assertTrue(f.flipY() && !f.flipX());
        assertEquals(1, f.picked());
        // An unknown value is the default, mirrored
        f.set("sideways");
        assertEquals("horizontal", f.value());
        f.pick(1);
        assertEquals("vertical", f.value());
        assertFalse(f.draws());
    }
}
