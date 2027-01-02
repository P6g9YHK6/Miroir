package com.miroir.core;

import android.content.Context;


import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A target that plays the stream on TVs, listed with the others in one "Play on a TV" picker.
 * A TV found by several plays over the first in the build's list. Each loads the live MP4 by a
 * token of its own, good until that TV is done, and they need H.264 while any plays.
 */
public abstract class TvTarget implements Target {
    /** The TV comes in with its own token ({@link Hub#liveUrl}), never the PIN. */
    @Override public final boolean throughAccess() { return false; }

    /** TVs play the live MP4, picture in H.264 and sound in AAC. */
    @Override
    public java.util.Map<String, java.util.List<String>> plays() {
        return java.util.Collections.singletonMap("mp4", java.util.Arrays.asList("h264", "aac"));
    }

    private final ConcurrentHashMap<String, TvLink> links = new ConcurrentHashMap<>();
    private volatile Hub hub;

    /** The row's hint, under its title, when it's the build's only TV target */
    public abstract String hint(Context c);

    /** How a TV plays, tagged beside it in the picker: its title unless shorter */
    public String tag(Context c) { return title(c); }

    /** Looks for TVs while the picker is open. */
    public abstract TvFinder finder(Context context, TvFinder.Listener listener);

    /** One TV, not started yet. */
    protected abstract TvLink open(String key, int port, String name, TvLink.Listener listener, Hub hub);

    @Override public void attach(Hub hub) { this.hub = hub; }

    @Override public void detach() {
        stop(null);
        hub = null;
    }

    public List<TvLink> playing() { return new ArrayList<>(links.values()); }

    /** Runs where the service changes the stream, so H.264 is on before the TV loads it. */
    public void play(String key, int port, String name) {
        Hub h = hub;
        if (h == null || key == null || links.containsKey(key)) return;
        if (h.soundOnly()) {
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "Sound only: there's no picture to play on a TV");
            return;
        }
        TvLink link = open(key, port, name, this::onState, h);
        links.put(key, link);
        // Before the TV loads it: a switch to H.264 would end its stream
        h.needH264(id(), true);
        link.start(phone -> {
            String url = h.liveUrl(phone, tv(key));
            // Asked as it was stopped: its token goes at once
            if (links.get(key) != link) h.doneWithLive(tv(key));
            return url;
        });
        h.tvsChanged();
    }

    /** Stops one TV by its key, or all with null. */
    public void stop(String key) {
        for (TvLink l : links.values()) {
            if (key == null || l.key().equals(key)) {
                links.remove(l.key());
                l.stop();
                Hub h = hub;
                if (h != null) h.doneWithLive(tv(l.key()));
            }
        }
        letGo();
    }

    private void onState(TvLink link, TvLink.State state) {
        if (state != TvLink.State.FAILED && state != TvLink.State.ENDED) {
            Hub h = hub;
            if (h != null) h.tvsChanged();
            return;
        }
        if (!links.remove(link.key(), link)) return;
        Hub h = hub;
        if (h != null) h.doneWithLive(tv(link.key()));
        if (state == TvLink.State.FAILED) {
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "Couldn't play the stream on " + link.name());
        }
        letGo();
    }

    /** Who one TV is to {@link Hub#liveUrl}. */
    private String tv(String key) { return id() + "/" + key; }

    /** With no TV left: H.264 goes */
    private void letGo() {
        Hub h = hub;
        if (h == null) return;
        if (links.isEmpty()) h.needH264(id(), false);
        h.tvsChanged();
    }
}
