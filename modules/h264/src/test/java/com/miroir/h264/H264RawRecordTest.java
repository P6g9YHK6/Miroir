package com.miroir.h264;

import org.junit.Test;

import java.nio.ByteBuffer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class H264RawRecordTest {

    private static final byte[] SETS = H264Streamer.withStartCodes(new byte[]{0x67, 1, 2}, new byte[]{0x68, 3});

    private static byte[] data(byte[] record) {
        byte[] d = new byte[record.length - H264Streamer.RAW_HEADER];
        System.arraycopy(record, H264Streamer.RAW_HEADER, d, 0, d.length);
        return d;
    }

    @Test
    public void parameterSetsGetStartCodes() {
        assertArrayEquals(new byte[]{0, 0, 0, 1, 0x67, 1, 2, 0, 0, 0, 1, 0x68, 3}, SETS);
    }

    @Test
    public void headerHoldsSizeFlagAndTimestamp() {
        byte[] frame = {0, 0, 0, 1, 0x41, 9};
        ByteBuffer b = ByteBuffer.wrap(H264Streamer.rawRecord(null, frame, 5_000_000_000L, false));
        assertEquals(frame.length, b.getInt());
        assertEquals(0, b.get());
        assertEquals(5_000_000_000L, b.getLong());
        assertArrayEquals(frame, data(b.array()));
    }

    @Test
    public void keyframeStartsWithParameterSets() {
        byte[] frame = {0, 0, 0, 1, 0x65, 9};
        byte[] record = H264Streamer.rawRecord(SETS, frame, 1, true);
        assertEquals(1, record[4]);
        assertEquals(SETS.length + frame.length, ByteBuffer.wrap(record).getInt());
        assertArrayEquals(ByteBuffer.allocate(SETS.length + frame.length).put(SETS).put(frame).array(), data(record));
    }

    @Test
    public void parameterSetsAreNotDoubled() {
        byte[] longCode  = {0, 0, 0, 1, 0x67, 1, 2, 0, 0, 0, 1, 0x65, 9};
        byte[] shortCode = {0, 0, 1, 0x67, 1, 2, 0, 0, 1, 0x65, 9};
        assertArrayEquals(longCode, data(H264Streamer.rawRecord(SETS, longCode, 1, true)));
        assertArrayEquals(shortCode, data(H264Streamer.rawRecord(SETS, shortCode, 1, true)));
    }
}
