package com.miroir.stamp;

import android.content.Context;

import org.robolectric.RuntimeEnvironment;

import com.miroir.core.VideoStep;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class StampModTest {
    @Test
    public void stampIsTheLocalDateAndTime() {
        // 2026-12-23 13:05:09 UTC
        String text = StampMod.text(1798031109000L, Locale.UK, TimeZone.getTimeZone("Europe/Zurich"));
        assertTrue(text, text.contains("2026"));
        assertTrue(text, text.contains("14:05:09"));
    }

    @Test
    public void eachStampHasItsCornerAndWords() {
        Context c = RuntimeEnvironment.getApplication();
        StampMod kind = new StampMod();
        VideoStep a = kind.step(), b = kind.step();
        assertNotSame(a, b);
        assertEquals("bl", a.value());
        b.set("tl Front door");
        assertEquals("tl Front door", b.value());
        assertEquals(2, b.picked());
        assertEquals("Front door", b.words());
        // The words are the app's: here, outside it, their names
        assertEquals("stamp_tl · \"Front door\"", b.summary(c));
        b.pick(1);
        b.words("  ");
        assertEquals("br", b.value());
        // Unknown corners are the default one
        a.set("middle");
        assertEquals("bl", a.value());
        assertTrue(a.draws());
    }
}
