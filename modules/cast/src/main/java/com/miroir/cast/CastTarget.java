package com.miroir.cast;

import com.miroir.core.ErrorReporter;
import android.content.Context;

import com.miroir.cast.R;
import com.miroir.core.Hub;
import com.miroir.core.TvFinder;
import com.miroir.core.TvLink;
import com.miroir.core.TvTarget;

/** Google Cast: Chromecast, Google TV and Android TV. */
public final class CastTarget extends TvTarget {
    @Override public String id() { return "cast"; }
    @Override public String title(Context c) { return com.miroir.core.Words.get(c, "cast_label"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "cast_hint"); }
    @Override public String tag(Context c) { return com.miroir.core.Words.get(c, "cast_tag"); }

    @Override public java.util.List<com.miroir.core.Part.Use> worksWith() {
        return com.miroir.core.Part.Use.list(new com.miroir.core.Part.Use("Chromecast, Google TV", "", false));
    }

    @Override public TvFinder finder(Context context, TvFinder.Listener listener) { return new CastFinder(context, listener); }

    @Override protected TvLink open(String key, int port, String name, TvLink.Listener listener, Hub hub) {
        String n = name != null && !name.isEmpty() ? name : key;
        ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Playing on " + n);
        return new CastSession(key, port > 0 ? port : 8009, n, CastSession::openTls, listener);
    }
}
