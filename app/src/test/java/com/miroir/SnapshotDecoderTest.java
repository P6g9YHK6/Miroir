package com.miroir;

import org.junit.Test;

import java.nio.ByteBuffer;

import static org.junit.Assert.assertArrayEquals;

public class SnapshotDecoderTest {

    /** Separate U and V planes with padded rows, as many decoders give them. */
    @Test
    public void planarWithPaddingBecomesNv21() {
        // 4x2 picture, rows padded to 6 bytes; chroma 2x1, rows padded to 4
        ByteBuffer y = ByteBuffer.wrap(new byte[]{1, 2, 3, 4, 0, 0, 5, 6, 7, 8, 0, 0});
        ByteBuffer u = ByteBuffer.wrap(new byte[]{10, 11, 0, 0});
        ByteBuffer v = ByteBuffer.wrap(new byte[]{20, 21, 0, 0});
        byte[] out = new byte[12];
        SnapshotDecoder.toNv21(y, 6, 1, u, v, 4, 1, 0, 0, 4, 2, out);
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 20, 10, 21, 11}, out);
    }

    /** U and V interleaved (NV12 underneath), each plane stepping two bytes, and a crop off the top left. */
    @Test
    public void interleavedAndCropped() {
        // 4x4 luma, crop at (2,2) size 2x2
        byte[] luma = new byte[16];
        for (int i = 0; i < 16; i++) luma[i] = (byte) i;
        byte[] uv = {1, 2, 3, 4, 5, 6, 7, 8}; // 2 rows of U,V,U,V
        ByteBuffer u = ByteBuffer.wrap(uv);
        ByteBuffer v = ByteBuffer.wrap(uv, 1, 7).slice();
        byte[] out = new byte[6];
        SnapshotDecoder.toNv21(ByteBuffer.wrap(luma), 4, 1, u, v, 4, 2, 2, 2, 2, 2, out);
        assertArrayEquals(new byte[]{10, 11, 14, 15, 8, 7}, out);
    }
}
