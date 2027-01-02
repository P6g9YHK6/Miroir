package com.miroir.crop;

import com.miroir.core.VideoStep;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CropModTest {
    @Test
    public void edgesAreKeptAsAdbSendsThem() {
        VideoStep c = new CropMod().step();
        assertEquals("0,0,0,0", c.value());
        assertNull(c.crop());
        c.set(" 0, 4 ,0,6");
        assertEquals("0,4,0,6", c.value());
        assertArrayEquals(new float[]{0, .04f, 0, .06f}, c.crop(), 1e-6f);
        assertFalse(c.draws());
        // Too much cut, or not four numbers: the default
        c.set("50,0,45,0");
        assertEquals("0,0,0,0", c.value());
        c.set("1,2,3");
        assertEquals("0,0,0,0", c.value());
    }

    /** What adb's crop and the old crop setting may send: off, or four percents that leave enough. */
    @Test
    public void takesWhatAdbSends() {
        VideoStep c = new CropMod().step();
        for (String v : new String[]{"off", "OFF", "none", "0", "0,0,0,0", " 0, 4 ,0,6 ", "45,0,45,0"}) assertTrue(v, c.takes(v));
        for (String v : new String[]{"91,0,0,0", "45,0,46,0", "-1,0,0,0", "1,2,3", "a,b,c,d", "", null}) assertFalse(v, c.takes(v));
        c.set("1,2,3,4");
        c.set("off");
        assertNull(c.crop());
        c.set(" 0, 4 ,0,6 ");
        assertEquals("0,4,0,6", c.value());
    }

    /** An edge that would leave under 10 % across or down is held back; the others are as asked. */
    @Test
    public void levelsLeaveEnough() {
        VideoStep c = new CropMod().step();
        c.levels(new int[]{60, 0, 0, 0});
        c.levels(new int[]{60, 0, 50, 0});
        assertArrayEquals(new int[]{60, 0, 30, 0}, c.levels());
        c.levels(new int[]{60, 90, 30, 0});
        assertArrayEquals(new int[]{60, 90, 30, 0}, c.levels());
        assertEquals("60,90,30,0", c.value());
    }
}
