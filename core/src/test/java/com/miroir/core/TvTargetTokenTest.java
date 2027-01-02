package com.miroir.core;

import android.content.Context;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

public class TvTargetTokenTest {

    private final List<String> asked = new ArrayList<>(), done = new ArrayList<>();
    private final List<TvLink.Address> addresses = new ArrayList<>();

    private final Hub hub = (Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, a) -> {
        switch (m.getName()) {
            case "liveUrl": asked.add((String) a[1]); return "http://x/live.mp4?cast=" + a[1];
            case "doneWithLive": done.add((String) a[0]); return null;
            case "soundOnly": return false;
            default: return null;
        }
    });

    private final TvTarget target = new TvTarget() {
        @Override public String id() { return "cast"; }
        @Override public String title(Context c) { return "Cast"; }
        @Override public String hint(Context c) { return ""; }
        @Override public TvFinder finder(Context context, TvFinder.Listener listener) { return null; }
        @Override protected TvLink open(String key, int port, String name, TvLink.Listener listener, Hub h) {
            return new TvLink() {
                @Override public String key() { return key; }
                @Override public String name() { return name; }
                @Override public State state() { return State.PLAYING; }
                @Override public void start(Address address) { addresses.add(address); }
                @Override public void stop() {}
            };
        }
    };

    @Test
    public void eachTvHasItsOwnLinkAndLosesOnlyIt() throws Exception {
        target.attach(hub);
        target.play("a", 8009, "A");
        target.play("b", 8009, "B");
        InetAddress phone = InetAddress.getByName("192.168.1.2");
        String a = addresses.get(0).forTv(phone), b = addresses.get(1).forTv(phone);
        assertNotEquals(a, b);
        // Reloaded after a turn: the same TV asks as the same one
        assertEquals(a, addresses.get(0).forTv(phone));
        target.stop("a");
        assertEquals(java.util.Collections.singletonList("cast/a"), done);
        // A late reload from a stopped TV gives its token back at once
        addresses.get(0).forTv(phone);
        assertEquals(java.util.Arrays.asList("cast/a", "cast/a"), done);
    }
}
