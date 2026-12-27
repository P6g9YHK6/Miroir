package com.miroir.core;

import java.io.IOException;
import java.net.Socket;
import java.util.Map;

/**
 * The viewer page in any browser: the page itself, its headset script, and its events (the
 * session, pauses, the heartbeat). What they say comes from the service, through the {@link Hub}.
 */
public interface Browsers extends Target {
    /** The page's own events, sent to every page open. Any thread may call it. */
    void push(String json);

    /** A request for the page ({@code "/"}), its events ({@code "/events"}) or {@code "/vr.js"}. */
    void serve(String path, Socket socket, Map<String, String> headers, String query) throws IOException;

    /** Pages open now. */
    int pages();

    /** Events dropped for pages that stopped reading, since the start. */
    long dropped();

    /** Every page is hung up; each comes back by itself if it still may. */
    void closeAll();
}
