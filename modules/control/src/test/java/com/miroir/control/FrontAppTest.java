package com.miroir.control;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FrontAppTest {

    @Test
    public void appsAreNamedButNotMiroirOrTheSystemScreens() {
        assertTrue(FrontApp.shown("com.google.android.youtube", "com.miroir"));
        assertTrue(FrontApp.shown("com.android.launcher3", "com.miroir"));
        assertFalse(FrontApp.shown("com.miroir", "com.miroir"));
        // The lock screen and the notification shade
        assertFalse(FrontApp.shown("com.android.systemui", "com.miroir"));
        assertFalse(FrontApp.shown("android", "com.miroir"));
        assertFalse(FrontApp.shown("", "com.miroir"));
    }
}
