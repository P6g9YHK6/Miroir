package com.miroir.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The NAL units of Annex-B data, found as {@link #units} finds them but without copying
 * them out: only where each starts and ends. Reused from frame to frame.
 */
public final class Nals {
    private int[] bounds = new int[32];
    private int count;

    /** Returns how many units there are. */
    public int scan(byte[] b, int offset, int length) {
        count = 0;
        int end = offset + length, start = -1, i = offset;
        while (i + 2 < end) {
            if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) {
                if (start >= 0) add(b, start, i);
                start = i + 3;
                i += 3;
            } else if (b[i + 2] != 0) {
                // A start code at i + 1 or i + 2 would need a zero there: none can start before i + 3
                i += 3;
            } else {
                i++;
            }
        }
        if (start >= 0 && start < end) add(b, start, end);
        return count;
    }

    public int start(int n) { return bounds[2 * n]; }
    public int end(int n) { return bounds[2 * n + 1]; }

    private void add(byte[] b, int from, int to) {
        // Drops the trailing zero that belongs to a following 4-byte start code
        while (to > from && b[to - 1] == 0) to--;
        if (2 * count + 2 > bounds.length) bounds = java.util.Arrays.copyOf(bounds, bounds.length * 2);
        bounds[2 * count] = from;
        bounds[2 * count + 1] = to;
        count++;
    }

    /** Splits Annex-B data on 00 00 01 / 00 00 00 01 start codes. */
    public static List<byte[]> units(byte[] b, int offset, int length) {
        List<byte[]> out = new ArrayList<>();
        int end = offset + length, start = -1, i = offset;
        while (i + 2 < end) {
            if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) {
                if (start >= 0) out.add(trimmed(b, start, i));
                start = i + 3;
                i += 3;
            } else {
                i++;
            }
        }
        if (start >= 0 && start < end) out.add(trimmed(b, start, end));
        return out;
    }

    /** Drops the trailing zero that belongs to a following 4-byte start code. */
    private static byte[] trimmed(byte[] b, int from, int to) {
        while (to > from && b[to - 1] == 0) to--;
        byte[] nal = new byte[to - from];
        System.arraycopy(b, from, nal, 0, nal.length);
        return nal;
    }
}
