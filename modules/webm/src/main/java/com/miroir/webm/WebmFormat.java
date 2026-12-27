package com.miroir.webm;

import com.miroir.core.DeadlineStream;
import com.miroir.core.ErrorReporter;
import com.miroir.core.FanOut;
import com.miroir.core.Format;
import com.miroir.core.Hub;
import com.miroir.core.SoundListener;
import com.miroir.core.SoundTrack;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** {@code /audio.webm}: the Opus sound in WebM, for the viewer page's {@code <audio>}. */
public final class WebmFormat implements Format, SoundListener {
    private Hub hub;
    private final FanOut listeners = new FanOut(50, this::changed);

    @Override public String id() { return "webm"; }
    @Override public String label() { return "WebM"; }
    @Override public List<String> carries() { return Collections.singletonList("opus"); }
    @Override public List<String> paths() { return Collections.singletonList("/audio.webm"); }
    @Override public void attach(Hub hub) { this.hub = hub; }

    private void changed(boolean ignored) {
        Hub h = hub;
        if (h != null) h.viewersChanged(false);
    }

    @Override public void soundPacket(SoundTrack track, byte[] packet, int samples, long ptsUs) {
        if ("opus".equals(track.codec) && listeners.size() > 0) {
            listeners.publish(WebmMuxer.cluster(ptsUs / 1000, packet, 0, packet.length), true);
        }
    }

    /** Their header named that encoder's channels. */
    @Override public void soundEnded(String codec) {
        if ("opus".equals(codec)) listeners.closeAll();
    }

    @Override public void serve(String path, Socket socket, Map<String, String> headers, String query) throws IOException {
        try {
            SoundTrack t = hub.sound("opus");
            if (t == null) { hub.httpError(socket, 503, "Opus audio is off"); return; }
            OutputStream os = new DeadlineStream(socket, 16 * 1024);
            os.write(("HTTP/1.1 200 OK\r\nContent-Type: audio/webm\r\n"
                + "Cache-Control: no-cache\r\nAccess-Control-Allow-Origin: *\r\nConnection: keep-alive\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
            listeners.serve(socket, os, WebmMuxer.header(t.channels, t.rate), false);
        } catch (IOException e) {
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Opus client disconnected");
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    @Override public int viewers() { return listeners.size(); }
    @Override public boolean wantsSound() { return listeners.size() > 0; }
    @Override public void closeAll() { listeners.closeAll(); }
}
