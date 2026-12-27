package com.miroir.wav;

import com.miroir.core.DeadlineStream;
import com.miroir.core.ErrorReporter;
import com.miroir.core.FanOut;
import com.miroir.core.Hub;
import com.miroir.core.RawSound;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * {@code /audio}: the sound as recorded, with its rate, channels and bits in the headers. The
 * viewer page plays it through Web Audio; players take it as raw PCM.
 */
public final class WavFormat implements RawSound {
    private Hub hub;
    // One chunk per read (about 32 ms)
    private final FanOut listeners = new FanOut(32, this::changed);

    @Override public String id() { return "wav"; }
    @Override public String label() { return "WAV"; }
    @Override public List<String> carries() { return Collections.singletonList("pcm"); }
    @Override public List<String> paths() { return Collections.singletonList("/audio"); }
    @Override public void attach(Hub hub) { this.hub = hub; }

    private void changed(boolean ignored) {
        Hub h = hub;
        if (h != null) h.viewersChanged(false);
    }

    @Override public void samples(byte[] pcm) {
        if (listeners.size() > 0) listeners.publish(pcm, true);
    }

    @Override public void serve(String path, Socket socket, Map<String, String> headers, String query) throws IOException {
        try {
            Hub.Recording r = hub.recording(socket);
            if (r == null) return;
            OutputStream out = new DeadlineStream(socket, 16 * 1024);
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: audio/raw\r\n"
                + "X-Audio-SampleRate: " + r.rate + "\r\nX-Audio-Channels: " + r.channels + "\r\nX-Audio-Bits: " + r.bits + "\r\n"
                + "Cache-Control: no-cache\r\nAccess-Control-Allow-Origin: *\r\nConnection: keep-alive\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
            out.flush();
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK,
                "Audio client connected sr=" + r.rate + " ch=" + r.channels + " (total=" + (listeners.size() + 1) + ")");
            listeners.serve(socket, out, new byte[0], false);
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    @Override public int viewers() { return listeners.size(); }
    @Override public boolean wantsSound() { return listeners.size() > 0; }
    @Override public void closeAll() { listeners.closeAll(); }
}
