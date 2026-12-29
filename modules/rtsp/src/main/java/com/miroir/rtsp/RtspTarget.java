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
    private volatile RtspServer server;


    @Override public String id() { return "rtsp"; }
    /** Its settings under the names they always had; a push's also as push_ and its id. */
    @Override public java.util.List<com.miroir.core.Setting> settings() { return java.util.Arrays.asList(com.miroir.core.Setting.toggle("rtsp", null, false).hint("rtsp_hint").view("switch_rtsp"), com.miroir.core.Setting.status("address").view("tv_rtsp_address"), com.miroir.core.Setting.who().view("slot_who_rtsp")); }
    @Override public String label() { return "RTSP"; }
    @Override public String title(android.content.Context c) { return com.miroir.core.Words.get(c, "rtsp_label"); }

    @Override public Map<String, List<String>> plays() {
        return Collections.singletonMap("rtp", Arrays.asList("h264", "opus", "pcm"));
    }

    /** It sends what the rtp module cuts into packets. */
    @Override public List<String> needs() { return Collections.singletonList("rtp"); }

    @Override public List<Part.Use> worksWith() {
        return Part.Use.list(new Part.Use("VLC", "", true), new Part.Use("Frigate, go2rtc", "", true),
            new Part.Use("Scrypted", "", true));
    }

    @Override public synchronized void start(Feed feed) {
        if (server == null) {
            com.miroir.core.Rtp rtp = com.miroir.core.Modules.first(com.miroir.core.Rtp.class);
            if (rtp != null) server = new RtspServer(feed, rtp);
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
