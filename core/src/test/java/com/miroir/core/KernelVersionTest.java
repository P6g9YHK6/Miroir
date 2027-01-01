package com.miroir.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The unsent-data limit only on kernels that wake a writer it holds. */
public class KernelVersionTest {
    @Test
    public void readsTheKernelVersion() {
        String[][] cases = {
            {"6.1.23-android14-4-00257-g7e35917775b8-ab9964412", "true"}, {"6.6.30-android15", "true"},
            {"7.0.0", "true"}, {"5.15.110-android14-11", "false"}, {"4.14.186-g1b2c", "false"},
            {"6.0.9", "false"}, {"", "false"}, {null, "false"}, {"unknown", "false"},
        };
        for (String[] c : cases) assertEquals(c[0], Boolean.parseBoolean(c[1]), FanOut.kernelAtLeast(c[0], 6, 1));
    }
}
