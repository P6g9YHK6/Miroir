package com.miroir;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.IOException;
import java.net.URI;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Decides which viewer may control the phone and passes that viewer's input on. One viewer
 * controls at a time. Everything is forgotten when the stream stops.
 */
final class ControlSession {

    enum Rights {
        NONE, REQUEST, UNLIMITED;

        static Rights parse(String name) {
            for (Rights r : values()) if (r.name().equals(name)) return r;
            return NONE;
        }
    }

    interface Backends { InputBackend get(); }

    /** The camera in the stream, which a viewer controls without touching the screen. */
    interface Camera {
        /** A camera is in the stream. */
        boolean on();
        /** It replaces the screen, so there is no screen to touch. */
        boolean only();
        /** Runs on the main thread, with only the keys {@link #CAMERA_KEYS} checked. */
        void command(JSONObject m);
    }

    /** What a controlling viewer gets with a camera in the stream. */
    static final String CAMERA = "camera";
    static final String[] CAMERA_KEYS = {"torch", "focus", "stamp", "pause", "restart", "swap"};

    private static final Camera NO_CAMERA = new Camera() {
        @Override public boolean on() { return false; }
        @Override public boolean only() { return false; }
        @Override public void command(JSONObject m) {}
    };

    interface Host {
        /** Ask the person holding the phone; the reply goes to {@link #answer}. */
        void ask(int id, String who);
        void askOver();
        /** Control became possible or impossible, or someone started or stopped controlling. */
        void changed();
    }

    static final long ASK_MS = 30_000, BLOCK_MS = 5 * 60_000;
    static final int  MAX_REFUSALS = 3;

    /** One open /control connection. */
    private static final class Client {
        final WebSocketConnection ws;
        final Closeable socket;
        final String key, who;
        Client(WebSocketConnection ws, Closeable socket, String key, String who) {
            this.ws = ws; this.socket = socket; this.key = key; this.who = who;
        }
    }

    private static final class Refusals { int count; long blockedUntil; }

    private final Host host;
    private final Backends backends;
    private final Camera camera;
    private final AuthLimiter.Clock clock;
    private final Handler main = new Handler(Looper.getMainLooper());
    // Answers come from the main thread, which mustn't touch sockets
    private final ScheduledExecutorService sender = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ControlSender");
        t.setDaemon(true);
        return t;
    });
    private final SecureRandom random = new SecureRandom();

    private Rights rights = Rights.NONE;
    private boolean open, paused;
    private final Set<Client> clients = new HashSet<>();
    private final Map<String, Refusals> refusals = new HashMap<>();
    private volatile Client controller;
    private Client asking;
    private List<String> offered;
    private int askId;
    // Proves an approved viewer is the same one after its connection dropped
    private String grant;

    private final Runnable askTimeout = () -> endAsk("no_answer", true);

    ControlSession(Host host, Backends backends, AuthLimiter.Clock clock) {
        this(host, backends, NO_CAMERA, clock);
    }

    /** The device is a TV: viewers get its remote's keys instead of touch. */
    private volatile boolean tv;

    void setTv(boolean tv) { this.tv = tv; }

    ControlSession(Host host, Backends backends, Camera camera, AuthLimiter.Clock clock) {
        this.host = host;
        this.backends = backends;
        this.camera = camera;
        this.clock = clock;
    }

    /** How the screen is controlled, or null if it can't be or isn't in the stream. */
    private InputBackend screen() { return camera.only() ? null : backends.get(); }

    /** What a controlling viewer may do now, or null if nothing. */
    private List<String> features() {
        InputBackend b = screen();
        List<String> f = new ArrayList<>();
        if (b != null) f.addAll(b.features());
        if (b != null && tv) {
            f.removeAll(InputBackend.TV_REMOVES);
            f.addAll(InputBackend.TV_ADDS);
        }
        if (camera.on()) f.add(CAMERA);
        return b == null && f.isEmpty() ? null : f;
    }

    // ---- From the service ----

    synchronized void open(Rights r) { open = true; paused = false; rights = r; }

    /** The stream stopped. */
    void close() {
        Set<Client> all;
        synchronized (this) {
            open = false;
            endAsk("ended", false);
            endControl("ended");
            refusals.clear();
            all = new HashSet<>(clients);
            clients.clear();
        }
        for (Client c : all) send(c, null);
    }

    void shutdown() { close(); sender.shutdown(); }

    synchronized void setRights(Rights r) {
        if (rights == r) return;
        rights = r;
        if (r != Rights.REQUEST) endAsk("ended", false);
        // Tightening ends control too, so the setting always means what it says from now on
        if (r != Rights.UNLIMITED) endControl("ended");
        host.changed();
    }

    /** The person holding the phone took control back. An approved viewer has to ask again. */
    synchronized void stopControl() {
        if (controller == null && grant == null) return;
        endControl("ended");
        host.changed();
    }

    /** Input is dropped while the stream is paused: the viewer can't see what they'd be touching. */
    synchronized void setPaused(boolean on) {
        paused = on;
        if (on) releaseInput();
    }

    /** The way to control the screen, or the camera in the stream, came or went. */
    synchronized void backendChanged() {
        List<String> f = features();
        if (f == null) {
            endAsk("unavailable", false);
            endControl("unavailable");
        } else if (controller != null && !f.equals(offered)) {
            // Another way to control took over: nothing may stay pressed, and the page shows what works now
            releaseInput();
            give(controller);
        }
        host.changed();
    }

    /** Passes what was copied on the phone to whoever is controlling it. */
    synchronized void copied(String text) {
        if (controller == null || paused || !open) return;
        try {
            send(controller, new JSONObject().put("clip", text).toString());
        } catch (JSONException ignored) {}
    }

    synchronized Rights rights() { return rights; }

    synchronized boolean available() { return open && rights != Rights.NONE && features() != null; }

    /** The address of whoever is controlling, or null. */
    String controllerName() {
        Client c = controller;
        return c != null ? c.who : null;
    }

    synchronized void answer(int id, boolean allow) {
        if (asking == null || id != askId) return;
        if (!allow) { endAsk("denied", true); return; }
        Client c = asking;
        endAsk(null, false);
        byte[] token = new byte[16];
        random.nextBytes(token);
        StringBuilder hex = new StringBuilder();
        for (byte b : token) hex.append(String.format(Locale.ROOT, "%02x", b));
        // Whoever was approved before loses it, connected or not
        endControl("ended");
        grant = hex.toString();
        give(c);
    }

    // ---- From a viewer's connection ----

    /** Handles one viewer until it disconnects. {@code key} identifies its address. */
    void serve(WebSocketConnection ws, Closeable socket, String key, String who) throws IOException {
        Client c = new Client(ws, socket, key, who);
        synchronized (this) {
            if (!open) return;
            clients.add(c);
        }
        try {
            for (String text; (text = ws.read()) != null; ) {
                try {
                    handle(c, new JSONObject(text));
                } catch (JSONException e) {
                    throw new IOException("Bad control message");
                }
            }
        } finally {
            gone(c);
        }
    }

    private synchronized void gone(Client c) {
        clients.remove(c);
        // Counts as a refusal, or hanging up would allow asking over and over
        if (asking == c) endAsk(null, true);
        if (controller == c) {
            controller = null;
            releaseInput();
            host.changed();
        }
    }

    private void handle(Client c, JSONObject m) throws JSONException {
        String type = m.getString("t");
        if (type.equals("start")) { start(c, m.optString("grant")); return; }
        if (controller != c) return;
        switch (type) {
            case "touch": {
                // A TV has no touch screen to act on
                if (tv) break;
                int action = m.getInt("a"), pointer = m.getInt("p");
                float x = screenX(fraction(m, "x")), y = screenY(fraction(m, "y"));
                if (action < InputBackend.DOWN || action > InputBackend.CANCEL) throw new JSONException("action");
                input(c, b -> b.touch(action, pointer, x, y));
                break;
            }
            case "scroll": {
                float x = screenX(fraction(m, "x")), y = screenY(fraction(m, "y"));
                // A mirrored picture scrolls the other way on the screen
                float dx = flipX ? -number(m, "dx") : number(m, "dx"), dy = flipY ? -number(m, "dy") : number(m, "dy");
                input(c, b -> b.scroll(x, y, dx, dy));
                break;
            }
            case "text": {
                String text = m.getString("text");
                if (!text.isEmpty()) input(c, b -> b.text(text));
                break;
            }
            case "key": {
                String name = m.getString("key");
                input(c, b -> b.key(name));
                break;
            }
            case "button": {
                String name = m.getString("name");
                input(c, b -> { List<String> f = features(); if (f != null && f.contains(name)) b.button(name); });
                break;
            }
            case CAMERA: {
                // Only what is known, checked here, where a bad message can still end the connection
                JSONObject cmd = new JSONObject();
                for (String k : CAMERA_KEYS) if (m.has(k)) cmd.put(k, m.getBoolean(k));
                if (m.has("zoom")) cmd.put("zoom", fraction(m, "zoom"));
                camera(c, cmd);
                break;
            }
            default: break;
        }
    }

    private static float number(JSONObject m, String name) throws JSONException {
        double d = m.getDouble(name);
        if (Double.isNaN(d) || Double.isInfinite(d)) throw new JSONException(name);
        return (float) d;
    }

    /** How a spot on the stream maps to the screen: x start and size, the part's left and right, then the same for y. */
    private static volatile float[] picture = {0, 1, 0, 1, 0, 1, 0, 1};

    /** The stream shows {@code crop} of a {@code screenW} by {@code screenH} screen in {@code outW} by {@code outH}. */
    static void setPicture(Crop crop, int outW, int outH, int screenW, int screenH) {
        if (crop.none() || outW <= 0 || outH <= 0 || screenW <= 0 || screenH <= 0) {
            picture = new float[]{0, 1, 0, 1, 0, 1, 0, 1};
            return;
        }
        float[] r = crop.place(outW, outH, screenW, screenH);
        float keptW = (100 - crop.left - crop.right) / 100f, keptH = (100 - crop.top - crop.bottom) / 100f;
        float left = crop.left / 100f, top = crop.top / 100f;
        // A touch on the bars around the part, if any, is held at the part's edge
        picture = new float[]{
            left - r[0] / r[2] * keptW, outW / r[2] * keptW, left, left + keptW,
            top - r[1] / r[3] * keptH, outH / r[3] * keptH, top, top + keptH};
    }

    // The stream mirrored left to right, or upside down: a spot on it is on the other side of the screen
    private static volatile boolean flipX, flipY;

    static void setFlip(boolean x, boolean y) { flipX = x; flipY = y; }

    /** A spot on the stream, as a share of it, as a share of the whole screen. */
    static float screenX(float x) { return map(picture, 0, flipX ? 1 - x : x); }
    static float screenY(float y) { return map(picture, 4, flipY ? 1 - y : y); }

    private static float map(float[] p, int at, float v) {
        return Math.max(p[at + 2], Math.min(p[at + 3], p[at] + v * p[at + 1]));
    }

    private static float fraction(JSONObject m, String name) throws JSONException {
        return Math.max(0, Math.min(1, number(m, name)));
    }

    private interface Input { void on(InputBackend backend); }

    private void input(Client c, Input i) {
        main.post(() -> {
            InputBackend b = screen();
            synchronized (this) { if (b == null || paused || controller != c) return; }
            i.on(b);
        });
    }

    /** Not held back by a pause: lifting the privacy pause is one of them. */
    private void camera(Client c, JSONObject cmd) {
        main.post(() -> {
            synchronized (this) { if (controller != c || offered == null || !offered.contains(CAMERA)) return; }
            camera.command(cmd);
        });
    }

    private void releaseInput() {
        main.post(() -> {
            InputBackend b = screen();
            if (b != null) b.release();
        });
    }

    private synchronized void start(Client c, String shownGrant) {
        if (controller == c || asking == c) return;
        if (!available()) { send(c, state("unavailable")); return; }
        if (rights == Rights.UNLIMITED || (grant != null && MiroirService.constantTimeEquals(shownGrant, grant))) {
            if (controller != null) {
                send(controller, state("ended"));
                releaseInput();
            }
            give(c);
            return;
        }
        Refusals r = refusals.get(c.key);
        if (r != null && clock.now() < r.blockedUntil) { send(c, state("blocked")); return; }
        if (asking != null) { send(c, state("busy")); return; }
        asking = c;
        askId = random.nextInt();
        main.postDelayed(askTimeout, ASK_MS);
        host.ask(askId, c.who);
        send(c, state("asking"));
    }

    private void give(Client c) {
        List<String> f = features();
        if (f == null) {
            // The backend or the camera went away just now
            controller = null;
            send(c, state("unavailable"));
            return;
        }
        controller = c;
        JSONObject m = new JSONObject();
        try {
            m.put("state", "on").put("features", new JSONArray(offered = f));
            if (grant != null) m.put("grant", grant);
        } catch (JSONException e) {
            controller = null;
            send(c, state("unavailable"));
            return;
        }
        send(c, m.toString());
        host.changed();
    }

    private synchronized void endAsk(String why, boolean refused) {
        if (asking == null) return;
        Client c = asking;
        asking = null;
        main.removeCallbacks(askTimeout);
        if (refused) {
            Refusals r = refusals.get(c.key);
            if (r == null) refusals.put(c.key, r = new Refusals());
            if (++r.count >= MAX_REFUSALS) {
                r.count = 0;
                r.blockedUntil = clock.now() + BLOCK_MS;
            }
        } else if (why == null) {
            refusals.remove(c.key);
        }
        if (why != null) send(c, state(why));
        host.askOver();
    }

    private void endControl(String why) {
        grant = null;
        Client c = controller;
        if (c == null) return;
        controller = null;
        releaseInput();
        send(c, state(why));
    }

    private static String state(String name) { return "{\"state\":\"" + name + "\"}"; }

    /** Sends {@code text}, or hangs up when it's null. */
    private void send(Client c, String text) {
        try {
            sender.execute(() -> {
                try {
                    if (text != null) c.ws.send(text);
                    else c.socket.close();
                } catch (IOException e) {
                    // Its reading thread notices too and cleans up
                    try { c.socket.close(); } catch (IOException ignored) {}
                }
            });
        } catch (RejectedExecutionException e) {
            try { c.socket.close(); } catch (IOException ignored) {}
        }
    }

    // ---- Who may connect ----

    /**
     * Keeps other websites out: a browser lets any page open a WebSocket to the phone, but always
     * says which site it came from. {@code anyHost} is false without a login, where a site could
     * otherwise point its own name at the phone and pass as the phone's page.
     */
    static boolean isSameSite(Map<String, String> headers, boolean anyHost) {
        String origin = headers.get("origin"), host = headers.get("host");
        if (origin == null || host == null || host.isEmpty()) return false;
        int scheme = origin.indexOf("://");
        if (scheme < 0 || !origin.substring(scheme + 3).equalsIgnoreCase(host)) return false;
        return anyHost || isLocalName(host);
    }

    /**
     * Whether a Host header names the phone in a way no outside website can: an IP address,
     * localhost, a name without a dot, or one under .local, .lan, .home.arpa, .internal or
     * Tailscale's .ts.net. A site that points its own name at the phone (DNS rebinding) never has
     * one of these. No Host at all (old clients, never a browser) passes too.
     */
    static boolean isLocalName(String hostAndPort) {
        if (hostAndPort == null || hostAndPort.isEmpty()) return true;
        String name;
        try {
            name = new URI("http://" + hostAndPort).getHost();
        } catch (java.net.URISyntaxException e) {
            return false;
        }
        if (name == null) return false;
        name = name.toLowerCase(Locale.ROOT);
        if (name.endsWith(".")) name = name.substring(0, name.length() - 1);
        return name.startsWith("[") || name.matches("\\d{1,3}(\\.\\d{1,3}){3}") || name.equals("localhost")
            || name.indexOf('.') < 0 || name.endsWith(".local") || name.endsWith(".lan")
            || name.endsWith(".home.arpa") || name.endsWith(".internal") || name.endsWith(".ts.net");
    }
}
