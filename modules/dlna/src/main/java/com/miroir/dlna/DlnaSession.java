package com.miroir.dlna;

import com.miroir.core.ErrorReporter;
import com.miroir.core.TvLink;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plays the stream on one DLNA TV (UPnP MediaRenderer): reads its description for the AVTransport
 * control address, sends SetAVTransportURI and Play, and asks how it's going every few seconds.
 */
public final class DlnaSession implements TvLink {
    static final String AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1";
    /** Tests ask more often */
    static int pollMs = 3000;
    /** Time a TV gets to start playing */
    private static final int START_MS = 30_000;
    /** Polls in a row without an answer before giving up */
    private static final int MISSES = 4;

    final String location;
    private final TvLink.Listener listener;
    private final Cuts cuts;
    private volatile String name;
    private volatile String control;
    private volatile boolean stopping;
    private volatile TvLink.State state = TvLink.State.CONNECTING;
    private Thread thread;
    private final Object playLock = new Object();
    private boolean inPlay, stopAfterPlay;

    /** When Miroir itself last ended the TVs' streams (uptime ms), rebuilding the encoder */
    interface Cuts { long last(); }

    DlnaSession(String location, String name, TvLink.Listener listener, Cuts cuts) {
        this.location = location;
        this.name = name != null && !name.isEmpty() ? name : hostOf(location);
        this.listener = listener;
        this.cuts = cuts;
    }

    @Override public String key() { return location; }
    @Override public String name() { return name; }
    @Override public TvLink.State state() { return state; }

    @Override public synchronized void start(TvLink.Address address) {
        if (thread != null) return;
        thread = new Thread(() -> run(address), "DLNA " + name);
        thread.setDaemon(true);
        thread.start();
    }

    /** Stops the player on the TV. */
    @Override public void stop() {
        stopping = true;
        Thread t = thread;
        if (t != null) t.interrupt();
        synchronized (playLock) {
            // Sent once play() is done, or it would reach the TV before SetAVTransportURI or Play
            if (inPlay) { stopAfterPlay = true; return; }
        }
        String c = control;
        if (c == null) return;
        new Thread(() -> sendStop(c), "DLNA stop").start();
    }

    private static void sendStop(String c) {
        try { soap(c, "Stop", "<InstanceID>0</InstanceID>"); } catch (IOException ignored) {}
    }

    private void run(TvLink.Address address) {
        boolean played = false;
        try {
            Description d = Description.parse(location, get(location));
            if (d.control == null) throw new IOException("not a DLNA player");
            control = d.control;
            if (d.name != null && name.equals(hostOf(location))) name = d.name;
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Playing on " + name);
            if (stopping) return;
            InetAddress phone = phoneAddress(new URL(location));
            play(address.forTv(phone));
            long since = System.currentTimeMillis();
            int missed = 0;
            while (!stopping) {
                Thread.sleep(pollMs);
                String tv;
                try {
                    tv = transportState(soap(control, "GetTransportInfo", "<InstanceID>0</InstanceID>"));
                    missed = 0;
                } catch (IOException e) {
                    if (stopping) break;
                    if (++missed >= MISSES) throw new IOException("the TV stopped answering");
                    continue;
                }
                // A stop that came during the poll: its STOPPED isn't a restart to play through
                if (stopping) break;
                if ("PLAYING".equals(tv)) {
                    played = true;
                    set(TvLink.State.PLAYING);
                } else if ("STOPPED".equals(tv) || "NO_MEDIA_PRESENT".equals(tv)) {
                    if (played && android.os.SystemClock.uptimeMillis() - cuts.last() < 20_000) {
                        // Miroir restarted the stream (rotation, size): the TV loads it again
                        played = false;
                        since = System.currentTimeMillis();
                        play(address.forTv(phone));
                        continue;
                    }
                    // Stopped on the TV, or it gave up on the stream
                    if (played) break;
                    if (System.currentTimeMillis() - since > 6000) throw new IOException("the TV couldn't play the stream");
                } else if (!played && System.currentTimeMillis() - since > START_MS) {
                    throw new IOException("the TV didn't start playing");
                }
            }
        } catch (IOException e) {
            if (!stopping) {
                ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "DLNA to " + name + ": " + e.getMessage());
                set(played ? TvLink.State.ENDED : TvLink.State.FAILED);
                return;
            }
        } catch (InterruptedException ignored) {
        }
        set(TvLink.State.ENDED);
    }

    private void play(String url) throws IOException {
        synchronized (playLock) {
            if (stopping) return;
            inPlay = true;
        }
        try {
            soap(control, "SetAVTransportURI", "<InstanceID>0</InstanceID><CurrentURI>" + xml(url)
                + "</CurrentURI><CurrentURIMetaData>" + xml(didl(url)) + "</CurrentURIMetaData>");
            if (stopping) return;
            soap(control, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>");
            set(TvLink.State.BUFFERING);
        } finally {
            boolean stop;
            synchronized (playLock) {
                inPlay = false;
                stop = stopAfterPlay;
                stopAfterPlay = false;
            }
            if (stop) sendStop(control);
        }
    }

    private void set(TvLink.State s) {
        if (state == s) return;
        state = s;
        listener.onState(this, s);
    }

    /** The phone's own address as the TV reaches it: no packet is sent */
    private static InetAddress phoneAddress(URL tv) throws IOException {
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(InetAddress.getByName(tv.getHost()), tv.getPort() > 0 ? tv.getPort() : 80);
            return s.getLocalAddress();
        }
    }

    static String hostOf(String location) {
        try { return new URL(location).getHost(); } catch (IOException e) { return location; }
    }

    // ----- UPnP -----

    /** What the description says: the TV's name and its AVTransport control address. */
    static final class Description {
        final String name, control;
        Description(String name, String control) { this.name = name; this.control = control; }

        static Description parse(String location, String body) throws IOException {
            String name = tag(body, "friendlyName");
            String base = tag(body, "URLBase");
            String control = null;
            Matcher m = Pattern.compile("<service>(.*?)</service>", Pattern.DOTALL).matcher(body);
            while (m.find()) {
                String svc = m.group(1);
                String type = tag(svc, "serviceType");
                if (type != null && type.startsWith("urn:schemas-upnp-org:service:AVTransport:")) {
                    String c = tag(svc, "controlURL");
                    if (c != null) control = new URL(new URL(base != null ? base : location), c).toString();
                    break;
                }
            }
            return new Description(name != null ? unxml(name) : null, control);
        }
    }

    static String tag(String body, String name) {
        Matcher m = Pattern.compile("<(?:[A-Za-z0-9]+:)?" + name + "(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9]+:)?" + name + ">",
            Pattern.DOTALL).matcher(body);
        return m.find() ? m.group(1).trim() : null;
    }

    static String transportState(String reply) {
        String s = tag(reply, "CurrentTransportState");
        return s != null ? s : "";
    }

    static String envelope(String action, String args) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
            + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
            + "<s:Body><u:" + action + " xmlns:u=\"" + AV_TRANSPORT + "\">" + args + "</u:" + action + "></s:Body></s:Envelope>";
    }

    /** What the TV shows about the item: a live video named Miroir */
    static String didl(String url) {
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
            + " xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\">"
            + "<dc:title>Miroir</dc:title><upnp:class>object.item.videoItem</upnp:class>"
            + "<res protocolInfo=\"http-get:*:video/mp4:*\">" + xml(url) + "</res></item></DIDL-Lite>";
    }

    static String xml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    static String unxml(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    static String soap(String control, String action, String args) throws IOException {
        Reply r = http("POST", control, "Content-Type: text/xml; charset=\"utf-8\"\r\nSOAPAction: \"" + AV_TRANSPORT + "#" + action + "\"\r\n",
            envelope(action, args).getBytes(StandardCharsets.UTF_8));
        if (r.code != 200) {
            String fault = tag(r.body, "errorDescription");
            throw new IOException(action + " refused (" + r.code + (fault != null ? ", " + fault : "") + ")");
        }
        return r.body;
    }

    static String get(String url) throws IOException {
        Reply r = http("GET", url, "", null);
        if (r.code != 200) throw new IOException("description " + r.code);
        return r.body;
    }

    static final class Reply {
        final int code;
        final String body;
        Reply(int code, String body) { this.code = code; this.body = body; }
    }

    /**
     * Plain HTTP over a socket: TVs only speak HTTP, which Android's HTTP client refuses for apps
     * like this one, and allowing it there would allow it for the whole app.
     */
    static Reply http(String method, String url, String headers, byte[] body) throws IOException {
        URL u = new URL(url);
        if (!"http".equals(u.getProtocol())) throw new IOException("not http: " + url);
        int port = u.getPort() > 0 ? u.getPort() : 80;
        String path = u.getFile().isEmpty() ? "/" : u.getFile();
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(u.getHost(), port), 4000);
            s.setSoTimeout(6000);
            String head = method + " " + path + " HTTP/1.1\r\nHost: " + u.getHost() + ":" + port + "\r\nConnection: close\r\n"
                + "User-Agent: Miroir\r\n" + headers + (body != null ? "Content-Length: " + body.length + "\r\n" : "") + "\r\n";
            OutputStream out = s.getOutputStream();
            out.write(head.getBytes(StandardCharsets.UTF_8));
            if (body != null) out.write(body);
            out.flush();
            return parse(s.getInputStream());
        }
    }

    static Reply parse(InputStream in) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] b = new byte[4096];
        int n;
        // A description is a few KB: more is not a TV. Done once the reply is whole: TVs may keep the connection open
        while (all.size() < 256 * 1024 && (n = in.read(b)) > 0) {
            all.write(b, 0, n);
            Reply r = decode(all.toByteArray(), false);
            if (r != null) return r;
        }
        return decode(all.toByteArray(), true);
    }

    /** The reply in {@code raw}, or null while more is to come; at {@code eof}, what came. */
    static Reply decode(byte[] raw, boolean eof) throws IOException {
        int end = -1;
        for (int i = 0; i + 3 < raw.length; i++) {
            if (raw[i] == '\r' && raw[i + 1] == '\n' && raw[i + 2] == '\r' && raw[i + 3] == '\n') { end = i; break; }
        }
        if (end < 0) {
            if (eof) throw new IOException("no answer");
            return null;
        }
        String head = new String(raw, 0, end, StandardCharsets.ISO_8859_1);
        String[] lines = head.split("\r\n");
        String[] status = lines[0].split(" ");
        if (status.length < 2 || !status[0].startsWith("HTTP/")) throw new IOException("not HTTP");
        int code;
        try { code = Integer.parseInt(status[1]); } catch (NumberFormatException e) { throw new IOException("not HTTP"); }
        boolean chunked = false;
        int length = -1;
        for (String l : lines) {
            String k = l.toLowerCase(java.util.Locale.ROOT);
            if (k.startsWith("transfer-encoding:") && k.contains("chunked")) chunked = true;
            if (k.startsWith("content-length:")) {
                try { length = Integer.parseInt(l.substring(15).trim()); } catch (NumberFormatException ignored) {}
            }
        }
        int from = end + 4;
        byte[] bodyBytes;
        if (chunked) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int i = from;
            boolean whole = false;
            while (i < raw.length) {
                int eol = i;
                while (eol + 1 < raw.length && !(raw[eol] == '\r' && raw[eol + 1] == '\n')) eol++;
                // The size line not whole yet
                if (eol + 1 >= raw.length) break;
                String size = new String(raw, i, eol - i, StandardCharsets.ISO_8859_1).split(";")[0].trim();
                int len;
                try { len = Integer.parseInt(size, 16); } catch (NumberFormatException e) { whole = true; break; }
                if (len < 0) throw new IOException("bad chunk size");
                if (len == 0) { whole = true; break; }
                int start = eol + 2;
                if (len > raw.length - start) {
                    if (eof) out.write(raw, start, raw.length - start);
                    break;
                }
                out.write(raw, start, len);
                i = start + len + 2;
            }
            if (!whole && !eof) return null;
            bodyBytes = out.toByteArray();
        } else {
            if (length < 0 && !eof) return null;
            if (length > raw.length - from && !eof) return null;
            int len = length >= 0 ? Math.min(length, raw.length - from) : raw.length - from;
            bodyBytes = java.util.Arrays.copyOfRange(raw, from, from + len);
        }
        return new Reply(code, new String(bodyBytes, StandardCharsets.UTF_8));
    }
}
