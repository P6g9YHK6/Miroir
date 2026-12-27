package com.miroir.stamp;

import org.junit.Test;

import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.assertTrue;

public class StampModTest {
    @Test
    public void stampIsTheLocalDateAndTime() {
        // 2026-12-23 13:05:09 UTC
        String text = StampMod.text(1798031109000L, Locale.UK, TimeZone.getTimeZone("Europe/Zurich"));
        assertTrue(text, text.contains("2026"));
        assertTrue(text, text.contains("14:05:09"));
    }
}
