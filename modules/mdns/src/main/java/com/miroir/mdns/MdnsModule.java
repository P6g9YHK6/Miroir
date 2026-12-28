package com.miroir.mdns;

import android.content.Context;

import com.miroir.core.Mdns;

/** The mDNS responder, one at a time. */
public final class MdnsModule implements Mdns {
    private MdnsResponder responder;

    @Override public String id() { return "mdns"; }
    @Override public String label() { return "mDNS"; }

    @Override public synchronized void start(Context c, String name, int port, boolean https) {
        stop();
        responder = new MdnsResponder(c, name, port, https);
        responder.start();
    }

    @Override public synchronized void stop() {
        if (responder != null) responder.stop();
        responder = null;
    }

    @Override public String claimedHost() { return MdnsResponder.claimedHost(); }
}
