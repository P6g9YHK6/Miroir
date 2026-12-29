package com.miroir.dlna;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import com.miroir.core.TvFinder;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Finds DLNA TVs (UPnP MediaRenderers) on the network: an SSDP search every few seconds, then each one's description. */
public final class DlnaFinder implements TvFinder {
    static final String RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1";
    private static final int EVERY_MS = 5000;

    private final Context context;
    private final TvFinder.Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, TvFinder.Tv> found = new LinkedHashMap<>();
    private final Set<String> asked = new HashSet<>();
    private volatile boolean running;
    private Thread thread;
    private ExecutorService describe;
    private WifiManager.MulticastLock lock;

    public DlnaFinder(Context context, TvFinder.Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    @Override public void start() {
        if (running) return;
        running = true;
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wifi != null) {
            lock = wifi.createMulticastLock("miroir-dlna");
            lock.setReferenceCounted(false);
            lock.acquire();
        }
        describe = Executors.newFixedThreadPool(2);
        thread = new Thread(this::search, "DLNA search");
        thread.setDaemon(true);
        thread.start();
    }

    @Override public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
        if (describe != null) describe.shutdownNow();
        describe = null;
        if (lock != null && lock.isHeld()) lock.release();
        lock = null;
    }

    static byte[] mSearch() {
        return ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: "
            + RENDERER + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
    }

    /** The LOCATION of a search answer, or null if it isn't one */
    static String location(String reply) {
        if (!reply.startsWith("HTTP/1.1 200")) return null;
        for (String line : reply.split("\r?\n")) {
            int c = line.indexOf(':');
            if (c > 0 && line.substring(0, c).trim().toLowerCase(Locale.ROOT).equals("location")) {
                String l = line.substring(c + 1).trim();
                return l.startsWith("http://") ? l : null;
            }
        }
        return null;
    }

    private void search() {
        try (DatagramSocket s = new DatagramSocket()) {
            s.setSoTimeout(500);
            InetAddress group = InetAddress.getByName("239.255.255.250");
            byte[] ask = mSearch();
            byte[] buf = new byte[2048];
            long next = 0;
            while (running) {
                long now = System.currentTimeMillis();
                if (now >= next) {
                    s.send(new DatagramPacket(ask, ask.length, group, 1900));
                    next = now + EVERY_MS;
                }
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    s.receive(p);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                String l = location(new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII));
                if (l != null) describe(l);
            }
        } catch (IOException ignored) {
            // No network: the picker says nothing was found
        }
    }

    private void describe(String location) {
        synchronized (asked) { if (!asked.add(location)) return; }
        ExecutorService ex = describe;
        if (ex == null) return;
        try {
            ex.execute(() -> {
                try {
                    DlnaSession.Description d = DlnaSession.Description.parse(location, DlnaSession.get(location));
                    if (d.control == null || !running) return;
                    String name = d.name != null ? d.name : DlnaSession.hostOf(location);
                    main.post(() -> {
                        if (!running) return;
                        found.put(location, new TvFinder.Tv(name, location, 0));
                        List<TvFinder.Tv> tvs = new ArrayList<>(found.values());
                        Collections.sort(tvs, (a, b) -> a.name.compareToIgnoreCase(b.name));
                        listener.onTvs(tvs);
                    });
                } catch (IOException e) {
                    // Try again on the next answer
                    synchronized (asked) { asked.remove(location); }
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }
}
