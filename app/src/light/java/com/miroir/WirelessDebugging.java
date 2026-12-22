package com.miroir;

import android.content.Context;

/** Miroir Light has no remote control: wireless debugging is never there. */
final class WirelessDebugging {

    enum State { UNSUPPORTED, NOT_SET_UP, OFF, CONNECTING, ON, DEBUGGING_OFF, NOT_FOUND, PAIRING_LOST }

    private WirelessDebugging() {}

    static InputBackend input() { return null; }
    static boolean isSupported() { return false; }
    static boolean isSetUp(Context c) { return false; }
    static State state(Context c) { return State.UNSUPPORTED; }
    static void hold(Context context, Object holder) {}
    static void release(Object holder) {}
}
