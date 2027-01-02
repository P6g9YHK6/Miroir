package com.miroir;

import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LicensesTest {

    @Test
    public void everyLibraryComesWithItsLicence() {
        Context ctx = RuntimeEnvironment.getApplication();
        for (String[] library : Licenses.LIBRARIES)
            assertTrue(library[0], Licenses.text(ctx, library[2]).length() > 1000);
        assertTrue(Licenses.text(ctx, Licenses.MIROIR[2]).contains("Mozilla Public License Version 2.0"));
    }

    @Test
    public void lgplComesWithTheGplItBuildsOn() {
        String text = Licenses.text(RuntimeEnvironment.getApplication(), "LGPL-3.0");
        assertTrue(text.contains("GNU LESSER GENERAL PUBLIC LICENSE"));
        assertTrue(text.contains("GNU GENERAL PUBLIC LICENSE"));
    }
}
