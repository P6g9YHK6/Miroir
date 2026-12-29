package com.miroir.core;

/**
 * A target the phone sends the stream to by itself, such as an RTMP server: on while the stream
 * runs and it's set up, keeping H.264 and the sound going with nobody watching.
 */
public interface Push extends Target {
    enum State { OFF, CONNECTING, LIVE, RETRYING }

    /** Starts pushing to {@code url} with {@code key}, or moves there; stops with an empty url. */
    void start(String url, String key);

    void stop();

    State state();

    /** What it sent over the last second or so, in kbit/s. */
    long kbps();

    /** The last error, null when none since it went live. */
    String error();

    /** Its own way out: nobody comes in through Access. */
    @Override default boolean throughAccess() { return false; }

    /** On, its address and its key, as push_ and its id, push_ID_url and push_ID_key, all guarded; then its state. */
    @Override
    default java.util.List<Setting> settings() {
        String p = "push_" + id();
        return java.util.Arrays.asList(Setting.toggle(p, null, true), Setting.text(p + "_url", "rtmp_url_label", true),
            Setting.secret(p + "_key", "rtmp_key_label"), Setting.status("state"));
    }
}
