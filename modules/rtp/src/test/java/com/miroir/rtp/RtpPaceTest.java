package com.miroir.rtp;

import com.miroir.core.Rtp;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RtpPaceTest {

    private static final Rtp.Out NOWHERE = (data, length) -> {};
    private static final byte[] FRAME = com.miroir.core.RawRecord.withStartCodes(new byte[][]{{0x65, 1, 2}});

    private static void frames(Rtp.Track t, int n) throws Exception {
        for (int i = 0; i < n; i++) t.h264(FRAME, 0, FRAME.length, i * 3000L, NOWHERE);
    }

    /** A Receiver Report with one block: {@code fraction} of 256 lost for {@code ssrc}. */
    static byte[] receiverReport(int ssrc, int fraction) {
        byte[] rr = new byte[32];
        rr[0] = (byte) 0x81;
        rr[1] = (byte) 201;
        rr[3] = 7;
        RtpPacketizer.putInt(rr, 4, 0x0badcafe);
        RtpPacketizer.putInt(rr, 8, ssrc);
        rr[12] = (byte) fraction;
        return rr;
    }

    @Test
    public void nothingToJudgeWithoutViewersOrFrames() throws Exception {
        RtpFormat f = new RtpFormat();
        assertTrue(f.reportsPace());
        assertEquals(-1f, f.worstDelivered(), 0);
        f.track(96, 90_000, 1, 0);
        assertEquals(-1f, f.worstDelivered(), 0);
    }

    @Test
    public void aViewerThatGetsEveryFrameKeepsUp() throws Exception {
        RtpFormat f = new RtpFormat();
        frames(f.track(96, 90_000, 1, 0), 30);
        assertEquals(1f, f.worstDelivered(), 0);
        // Each look counts from the last one
        assertEquals(-1f, f.worstDelivered(), 0);
    }

    @Test
    public void framesLostToABackedUpConnectionCount() throws Exception {
        RtpFormat f = new RtpFormat();
        Rtp.Track fast = f.track(96, 90_000, 1, 0), slow = f.track(96, 90_000, 2, 0);
        frames(fast, 30);
        frames(slow, 15);
        slow.missed(15);
        assertEquals(.5f, f.worstDelivered(), 1e-6);
    }

    @Test
    public void receiverReportsTellLossOverUdp() throws Exception {
        RtpFormat f = new RtpFormat();
        Rtp.Track t = f.track(96, 90_000, 0x1234, 0);
        frames(t, 30);
        assertFalse(t.rtcp(receiverReport(0x5678, 200), 0, 32)); // about another track: ignored
        assertTrue(t.rtcp(receiverReport(0x1234, 64), 0, 32));
        assertEquals(.75f, f.worstDelivered(), 1e-6);
        // Stale: a report counts for one look only
        frames(t, 30);
        assertEquals(1f, f.worstDelivered(), 0);
    }

    @Test
    public void aReportWithoutFramesStillCounts() throws Exception {
        RtpFormat f = new RtpFormat();
        Rtp.Track t = f.track(97, 48_000, 7, 0);
        byte[] sr = new byte[8 + 32];
        // A Sender Report from the viewer first, then the Receiver Report, in one compound packet
        sr[0] = (byte) 0x80;
        sr[1] = (byte) 200;
        sr[3] = 1;
        System.arraycopy(receiverReport(7, 128), 0, sr, 8, 32);
        t.rtcp(sr, 0, sr.length);
        assertEquals(.5f, f.worstDelivered(), 1e-6);
    }

    @Test
    public void garbageIsIgnored() throws Exception {
        RtpFormat f = new RtpFormat();
        Rtp.Track t = f.track(96, 90_000, 7, 0);
        assertFalse(t.rtcp(new byte[]{1, 2, 3}, 0, 3));
        byte[] cut = receiverReport(7, 255);
        assertFalse(t.rtcp(cut, 0, 20));
        assertEquals(-1f, f.worstDelivered(), 0);
    }

    @Test
    public void aViewerThatLeftNoLongerCounts() throws Exception {
        RtpFormat f = new RtpFormat();
        Rtp.Track t = f.track(96, 90_000, 1, 0);
        frames(t, 10);
        t.missed(10);
        t.close();
        assertEquals(-1f, f.worstDelivered(), 0);
    }
}
