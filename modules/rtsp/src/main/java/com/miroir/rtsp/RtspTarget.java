package com.miroir.rtsp;

import com.miroir.core.Part;
import com.miroir.core.Rtsp;

import java.net.Socket;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** RTSP for NVRs and players: H.264 with Opus or PCM over RTP, on the web port. */
public final class RtspTarget implements Rtsp {
    private final int title;
    private volatile RtspServer server;

    /** {@code title}: its name in the app's settings, a string resource of the app's. */
    public RtspTarget(int title) { this.title = title; }

    @Override public String id() { return "rtsp"; }
    @Override public String label() { return "RTSP"; }
    @Override public int title() { return title; }

    @Override public Map<String, List<String>> plays() {
        return Collections.singletonMap("rtp", Arrays.asList("h264", "opus", "pcm"));
    }

    /** It sends what the rtp module cuts into packets. */
    @Override public List<String> needs() { return Collections.singletonList("rtp"); }

    @Override public List<Part.Use> worksWith() {
        return Part.Use.list(new Part.Use("VLC", "", true), new Part.Use("Frigate, go2rtc", "", true),
            new Part.Use("Scrypted", "", false));
    }

    @Override public synchronized void start(Feed feed) {
        if (server == null) {
            com.miroir.core.Module rtp = com.miroir.core.Modules.find("rtp");
            if (rtp instanceof com.miroir.core.Rtp) server = new RtspServer(feed, (com.miroir.core.Rtp) rtp);
        }
    }

    @Override public synchronized void stop() {
        RtspServer s = server;
        server = null;
        if (s != null) s.stop();
    }

    @Override public void serve(Socket socket) {
        RtspServer s = server;
        if (s != null) {
            s.serve(socket);
        } else {
            try { socket.close(); } catch (java.io.IOException ignored) { }
        }
    }

    @Override public void closeClients() {
        RtspServer s = server;
        if (s != null) s.closeClients();
    }

    @Override public void detach() { stop(); }
}
