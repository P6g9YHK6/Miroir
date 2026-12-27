package com.miroir.dlna;

import android.content.Context;

import com.miroir.dlna.R;
import com.miroir.core.Hub;
import com.miroir.core.TvFinder;
import com.miroir.core.TvLink;
import com.miroir.core.TvTarget;

/** DLNA TVs: smart TVs, Kodi and other UPnP players. Keyed by their description URL. */
public final class DlnaTarget extends TvTarget {
    @Override public String id() { return "dlna"; }
    @Override public int title() { return R.string.dlna_label; }
    @Override public int hint() { return R.string.dlna_hint; }

    @Override public java.util.List<com.miroir.core.Part.Use> worksWith() {
        return com.miroir.core.Part.Use.list(new com.miroir.core.Part.Use("Smart TVs, Kodi", "", false));
    }

    @Override public TvFinder finder(Context context, TvFinder.Listener listener) { return new DlnaFinder(context, listener); }

    @Override protected TvLink open(String key, int port, String name, TvLink.Listener listener, Hub hub) {
        return new DlnaSession(key, name, listener, hub::streamsCut);
    }
}
