package com.miroir;

import java.util.List;

/** Looks for TVs while the picker is open. */
interface TvFinder {
    interface Listener { void onTvs(List<CastFinder.Tv> tvs); }

    void start();
    void stop();
}
