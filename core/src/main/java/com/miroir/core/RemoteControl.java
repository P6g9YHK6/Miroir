package com.miroir.core;

import android.content.Context;

import org.json.JSONObject;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;

/** Touch, keys and text from a viewer's page, by accessibility or wireless debugging: the phone's screen, for {@link Control}. */
public interface RemoteControl extends Controller {
    @Override default String drives() { return "screen"; }

    /** Who may take control: nobody, a viewer the person holding the phone lets in, or anyone. */
    enum Rights {
        NONE, REQUEST, UNLIMITED;

        public static Rights parse(String name) {
            for (Rights r : values()) if (r.name().equals(name)) return r;
            return NONE;
        }
    }

    /** Wireless debugging, the way in without the accessibility service. */
    enum Wireless { UNSUPPORTED, NOT_SET_UP, OFF, CONNECTING, ON, DEBUGGING_OFF, NOT_FOUND, PAIRING_LOST }

    /** How long a viewer's request waits for an answer. */
    long ASK_MS = 30_000;

    /** What the service does for a session. */
    interface Host {
        /** Ask the person holding the phone; the reply goes to {@link Session#answer}. */
        void ask(int id, String who);
        void askOver();
        /** Control became possible or impossible, or someone started or stopped controlling. */
        void changed();
        /** A camera is in the stream. */
        boolean cameraOn();
        /** It replaces the screen, so there is no screen to touch. */
        boolean cameraOnly();
        /** A viewer's camera buttons, on the main thread, the keys checked. */
        void camera(JSONObject command);
    }

    /** Who controls, while the stream runs: one viewer at a time. */
    interface Session {
        void setTv(boolean tv);
        void open(Rights rights);
        void close();
        void shutdown();
        void setRights(Rights rights);
        void stopControl();
        void setPaused(boolean on);
        void backendChanged();
        Rights rights();
        boolean available();
        /** The address of whoever controls, or null. */
        String controllerName();
        void answer(int id, boolean allow);
        /** A viewer's /control WebSocket, its upgrade answered: keeps it until it ends. */
        void serve(InputStream in, OutputStream out, Closeable socket, String key, String who) throws IOException;
    }

    Session session(Host host);

    /** A request from another website is refused: see the module. */
    boolean sameSite(Map<String, String> headers, boolean anyHost);

    /** The WebSocket upgrade's Sec-WebSocket-Accept for {@code key}. */
    String acceptKey(String key);

    /** How a spot on the stream maps to the screen: x start and size, the part's left and right, then the same for y. */
    void setPicture(float[] picture);

    /** The stream mirrored left to right, or upside down, after its sides were swapped when {@code swap}. */
    void setFlip(boolean x, boolean y, boolean swap);

    /** A way to touch the screen is there now. */
    boolean hasInput();

    boolean accessibilityEnabled(Context c);

    /** The accessibility service, as Android's settings name it. */
    String accessibilityService(Context c);

    /** Told when the accessibility service comes or goes. */
    void setScreenListener(Runnable r);

    boolean wirelessSupported();

    boolean wirelessSetUp(Context c);

    Wireless wireless(Context c);

    /** Keeps wireless debugging connected while {@code holder} wants it. */
    void holdWireless(Context c, Object holder);

    void releaseWireless(Object holder);

    /** The app in front, by name, or null. */
    String frontApp(Context c);
}
