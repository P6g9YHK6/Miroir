package com.miroir.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Random;

/** The scan skips bytes that can't start a start code, and still finds every unit. */
public class NalsScanTest {
    /** Every byte looked at: the reference. */
    private static int[] slow(byte[] b) {
        int[] out = new int[2 * b.length + 2];
        int n = 0, start = -1;
        for (int i = 0; i + 2 < b.length; i++) {
            if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) {
                if (start >= 0) { out[n++] = start; out[n++] = trim(b, start, i); }
                start = i + 3;
                i += 2;
            }
        }
        if (start >= 0 && start < b.length) { out[n++] = start; out[n++] = trim(b, start, b.length); }
        return java.util.Arrays.copyOf(out, n);
    }

    private static int trim(byte[] b, int from, int to) {
        while (to > from && b[to - 1] == 0) to--;
        return to;
    }

    @Test
    public void findsTheSameUnitsAsLookingAtEveryByte() {
        Random r = new Random(7);
        Nals nals = new Nals();
        for (int round = 0; round < 20_000; round++) {
            byte[] b = new byte[r.nextInt(64)];
            // Mostly 0, 1 and 2: start codes and near misses everywhere
            for (int i = 0; i < b.length; i++) b[i] = (byte) (r.nextInt(8) < 6 ? r.nextInt(3) : r.nextInt(256));
            int[] want = slow(b);
            int n = nals.scan(b, 0, b.length);
            assertEquals(java.util.Arrays.toString(b), want.length / 2, n);
            for (int k = 0; k < n; k++) {
                assertEquals(want[2 * k], nals.start(k));
                assertEquals(want[2 * k + 1], nals.end(k));
            }
        }
    }
}
