package com.miroir;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Finds Chromecasts and Google TVs on the network, by their mDNS service, with Android's own discovery. */
final class CastFinder implements TvFinder {
    static final String SERVICE = "_googlecast._tcp";

    static final class Tv {
        final String name, host;
        final int port;
        Tv(String name, String host, int port) { this.name = name; this.host = host; this.port = port; }
    }

    private final NsdManager nsd;
    private final TvFinder.Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Tv> found = new LinkedHashMap<>();
    /** Older Androids resolve one service at a time */
    private final ArrayDeque<NsdServiceInfo> toResolve = new ArrayDeque<>();
    private boolean resolving;
    private NsdManager.DiscoveryListener discovery;

    CastFinder(Context context, TvFinder.Listener listener) {
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        this.listener = listener;
    }

    @Override public void start() {
        if (discovery != null || nsd == null) return;
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String type) {}
            @Override public void onDiscoveryStopped(String type) {}
            @Override public void onStartDiscoveryFailed(String type, int code) { discovery = null; }
            @Override public void onStopDiscoveryFailed(String type, int code) {}
            @Override public void onServiceFound(NsdServiceInfo info) {
                main.post(() -> { toResolve.add(info); resolveNext(); });
            }
            @Override public void onServiceLost(NsdServiceInfo info) {
                main.post(() -> {
                    if (found.remove(info.getServiceName()) != null) publish();
                });
            }
        };
        try {
            nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (RuntimeException e) {
            discovery = null;
        }
    }

    @Override public void stop() {
        NsdManager.DiscoveryListener d = discovery;
        discovery = null;
        toResolve.clear();
        if (d != null) try { nsd.stopServiceDiscovery(d); } catch (RuntimeException ignored) {}
    }

    @SuppressWarnings("deprecation") // resolveService works on every version Miroir supports
    private void resolveNext() {
        if (resolving || discovery == null) return;
        NsdServiceInfo next = toResolve.poll();
        if (next == null) return;
        resolving = true;
        nsd.resolveService(next, new NsdManager.ResolveListener() {
            @Override public void onResolveFailed(NsdServiceInfo info, int code) {
                main.post(() -> { resolving = false; resolveNext(); });
            }
            @Override public void onServiceResolved(NsdServiceInfo info) {
                main.post(() -> {
                    resolving = false;
                    if (info.getHost() != null && discovery != null) {
                        found.put(info.getServiceName(), new Tv(nameOf(info), info.getHost().getHostAddress(), info.getPort()));
                        publish();
                    }
                    resolveNext();
                });
            }
        });
    }

    private void publish() {
        List<Tv> tvs = new ArrayList<>(found.values());
        Collections.sort(tvs, (a, b) -> a.name.compareToIgnoreCase(b.name));
        listener.onTvs(tvs);
    }

    /** The name set on the TV ("fn"), else the service name without its id */
    static String nameOf(NsdServiceInfo info) {
        Map<String, byte[]> txt = info.getAttributes();
        byte[] fn = txt != null ? txt.get("fn") : null;
        if (fn != null && fn.length > 0) return new String(fn, StandardCharsets.UTF_8);
        String n = info.getServiceName();
        return n.replaceFirst("-[0-9a-f]{32}$", "").replace('-', ' ');
    }
}
