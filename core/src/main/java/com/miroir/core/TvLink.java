package com.miroir.core;

import java.net.InetAddress;

/** One TV playing the stream. */
public interface TvLink {
    enum State { CONNECTING, BUFFERING, PLAYING, ENDED, FAILED }

    interface Listener { void onState(TvLink link, State state); }

    /** The address the TV loads, from the phone's own address as the TV reaches it. */
    interface Address { String forTv(InetAddress phone); }

    /** What it's known by in the list: a Cast TV's address, a DLNA TV's description URL */
    String key();
    String name();
    State state();
    void start(Address address);
    void stop();
}
