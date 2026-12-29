package com.miroir.eq;

import android.content.Context;

import com.miroir.core.AudioMod;
import com.miroir.core.AudioStep;

/** The equalizer, as a kind the audio composer adds: each step has its own five bands. */
public final class EqMod implements AudioMod {
    @Override public String id() { return "eq"; }
    @Override public String label() { return "Equalizer"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "eq_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "eq_hint"); }
    @Override public AudioStep step() { return new Equalizer(); }
}
