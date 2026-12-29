package com.miroir.text;

import android.content.Context;

import com.miroir.core.VideoStep;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TextModTest {
    private final Context c = RuntimeEnvironment.getApplication();

    @Test
    public void keepsItsCornerSizeAndWordsAsOneLine() {
        VideoStep t = new TextMod().step();
        assertEquals("tl medium", t.value());
        t.set("br large Front door");
        assertEquals("br large Front door", t.value());
        assertEquals("Front door", t.words());
        assertEquals(2, t.rowPicked(0));
        // Words that look like a corner stay words once past the start
        t.set("Back tl");
        assertEquals("tl medium Back tl", t.value());
    }

    @Test
    public void saysWhereAndWhat() {
        VideoStep t = new TextMod().step();
        t.set("bl small Garage");
        // The words are the app's: here, outside it, their names
        assertEquals("text_bl · \"Garage\"", t.summary(c));
    }

    @Test
    public void drawsOnlyWithWords() {
        VideoStep t = new TextMod().step();
        assertFalse(t.draws());
        t.words("Hello");
        assertTrue(t.draws());
        assertTrue(t.changed(0));
    }
}
