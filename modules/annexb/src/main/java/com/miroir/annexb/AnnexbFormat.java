package com.miroir.annexb;

import com.miroir.core.DeadlineStream;
import com.miroir.core.ErrorReporter;
import com.miroir.core.FanOut;
import com.miroir.core.Format;
import com.miroir.core.Hub;
import com.miroir.core.RawRecord;
import com.miroir.core.VideoListener;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * {@code /video.h264}: each frame as a {@link RawRecord}, for the viewer page's own decoder
 * (WebCodecs), with the least delay. In H.265 too, the codec named in X-Video-Codec.
 */
public final class AnnexbFormat implements Format, VideoListener {
    private Hub hub;
    private final FanOut viewers = new FanOut(30, this::changed);
    // The SPS and PPS with start codes, in front of each keyframe
    private volatile byte[] parameterSets;

    @Override public String id() { return "annexb"; }
    @Override public String label() { return "Raw H.264 and H.265"; }
    @Override public boolean reportsPace() { return true; }
    @Override public List<String> carries() { return java.util.Arrays.asList("h264", "h265"); }
    @Override public boolean takes(String codec) { return carries().contains(codec); }
    @Override public List<String> paths() { return Collections.singletonList("/video.h264"); }
    @Override public void attach(Hub hub) { this.hub = hub; }

    private void changed(boolean needKeyframe) {
        Hub h = hub;
        if (h != null) h.viewersChanged(needKeyframe);
    }

    @Override public void videoConfig(com.miroir.core.CodecConfig config, int width, int height) {
        parameterSets = config.annexB();
    }

    /** The new encoder's keyframe comes with its SPS and PPS: the page's decoder follows it. */
    @Override public void videoReplaced() { viewers.restartFromKeyframe(); }

    @Override public void videoFrame(byte[] frame, int length, long ptsUs, boolean key) {
        Hub h = hub;
        if (viewers.size() == 0 || h == null || h.paused()) return;
        viewers.publish(RawRecord.make(key ? parameterSets : null, frame, length, ptsUs, key), key);
    }

    @Override public void serve(String path, Socket socket, Map<String, String> headers, String query) throws IOException {
        int viewer = 0;
        try {
            Hub.Video v = hub.awaitVideo(socket);
            if (v == null) return;
            // Send the end of each frame right away instead of waiting for an acknowledgement
            socket.setTcpNoDelay(true);
            OutputStream os = new DeadlineStream(socket, 64 * 1024);
            os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n"
                + "X-Video-Codec: " + v.codec + "\r\nAccess-Control-Expose-Headers: X-Video-Codec\r\n"
                + "Cache-Control: no-cache\r\nAccess-Control-Allow-Origin: *\r\nConnection: keep-alive\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "H.264 client connected (total=" + (viewers.size() + 1) + ")");
            viewer = hub.viewerJoined(socket, headers, "H.264 WebCodecs");
            viewers.serve(socket, os, new byte[0], true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "H.264 client disconnected");
        } finally {
            hub.viewerLeft(viewer);
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    @Override public int viewers() { return viewers.size(); }
    @Override public float worstDelivered() { return viewers.worstDelivered(); }
    @Override public void restart() { viewers.restartFromKeyframe(); }
    @Override public void closeAll() { viewers.closeAll(); }
}
