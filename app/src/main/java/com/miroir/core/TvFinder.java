package com.miroir.core;

import java.util.List;

/** Looks for TVs while the picker is open. */
public interface TvFinder {
    final class Tv {
        public final String name, key;
        public final int port;
        public Tv(String name, String key, int port) { this.name = name; this.key = key; this.port = port; }
    }

    interface Listener { void onTvs(List<Tv> tvs); }

    void start();
    void stop();
}
