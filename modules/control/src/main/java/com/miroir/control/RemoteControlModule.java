package com.miroir.control;

import android.content.ComponentName;
import android.content.Context;

import com.miroir.core.Control;
import com.miroir.core.RemoteControl;

import org.json.JSONObject;

import java.util.Map;

/** The remote control: a viewer's touch, keys and text, by accessibility or wireless debugging. */
public final class RemoteControlModule implements RemoteControl {
    /** The target whose viewers control: the page's remote */
    static final String SOURCE = "browsers";

    /**
     * {@code service}: the accessibility service as the app's manifest declares it, by a name
     * Android keeps turned on across updates (an exception: a plugin can't declare one).
     */
    public RemoteControlModule(Class<? extends AccessibilityInput> service) {
        InputSources.service = service;
    }

    /** Wireless debugging's cleanup waits out a running stream, as the hub tells it. */
    @Override public void attach(com.miroir.core.Hub hub) { WirelessDebugging.streamActive = hub::streaming; }

    @Override public String id() { return "control"; }
    @Override public String label() { return "Remote control"; }
    @Override public String note() { return "accessibility, adb"; }

    @Override public Session session(Host host) {
        ControlSession s = new ControlSession(new ControlSession.Host() {
            @Override public void ask(int id, String who) { host.ask(id, who); }
            @Override public void askOver() { host.askOver(); }
            @Override public void changed() { host.changed(); }
        }, InputSources::active, new ControlSession.Camera() {
            @Override public boolean on() { return host.cameraOn(); }
            @Override public boolean only() { return host.cameraOnly(); }
            @Override public void command(JSONObject m) { host.camera(m); }
        }, android.os.SystemClock::elapsedRealtime) {
            // The browsers' remote is a source of Control: let while anyone may take control
            @Override public synchronized void open(Rights rights) {
                super.open(rights);
                Control.allow(SOURCE, rights != Rights.NONE);
            }

            @Override public synchronized void setRights(Rights rights) {
                super.setRights(rights);
                Control.allow(SOURCE, rights != Rights.NONE);
            }

            @Override public void close() {
                Control.allow(SOURCE, false);
                super.close();
            }

            @Override public void shutdown() {
                InputSources.setListener(null);
                InputSources.setCopyListener(null);
                super.shutdown();
            }
        };
        InputSources.setListener(s::backendChanged);
        InputSources.setCopyListener(s::copied);
        return s;
    }

    @Override public boolean sameSite(Map<String, String> headers, boolean anyHost) { return ControlSession.isSameSite(headers, anyHost); }
    @Override public String acceptKey(String key) { return WebSocketConnection.acceptKey(key); }
    @Override public void setPicture(float[] picture) { ControlSession.setPicture(picture); }
    @Override public void setFlip(boolean x, boolean y, boolean swap) { ControlSession.setFlip(x, y, swap); }
    @Override public boolean hasInput() { return InputSources.active() != null; }
    @Override public boolean accessibilityEnabled(Context c) { return InputSources.accessibilityEnabled(c); }
    @Override public String accessibilityService(Context c) { return new ComponentName(c, InputSources.service).flattenToString(); }
    @Override public void setScreenListener(Runnable r) { InputSources.setScreenListener(r); }
    @Override public boolean wirelessSupported() { return WirelessDebugging.isSupported(); }
    @Override public boolean wirelessSetUp(Context c) { return WirelessDebugging.isSetUp(c); }
    @Override public Wireless wireless(Context c) { return WirelessDebugging.state(c); }
    @Override public void holdWireless(Context c, Object holder) { WirelessDebugging.hold(c, holder); }
    @Override public void releaseWireless(Object holder) { WirelessDebugging.release(holder); }
    @Override public String frontApp(Context c) { return FrontApp.title(c); }
}
