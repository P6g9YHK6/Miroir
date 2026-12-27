package com.miroir;

/** One TV playing the stream, by Google Cast or DLNA. */
interface TvLink {
    String CAST = "cast", DLNA = "dlna";

    /** What it's known by in the list: the Cast TV's address, the DLNA TV's description URL */
    String key();
    String name();
    String kind();
    CastSession.State state();
    void start(CastSession.Address address);
    void stop();
}
