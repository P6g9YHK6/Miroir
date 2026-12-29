package com.miroir.turn;

import android.content.Context;

import com.miroir.core.VideoMod;
import com.miroir.core.VideoStep;

import java.util.Arrays;
import java.util.List;

/**
 * Everything before it in the chain, turned clockwise: for a phone or camera on a stand the other
 * way. A quarter turn swaps the stream's width and height.
 */
public final class TurnMod implements VideoMod {
    static final int[] TURNS = {90, 180, 270};

    @Override public String id() { return "turn"; }
    @Override public String label() { return "Turn"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "turn_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "turn_hint"); }
    @Override public VideoStep step() { return new Turn(); }

    /** "90" (the default), "180" or "270": degrees clockwise. */
    static final class Turn implements VideoStep {
        private volatile int picked;

        @Override public String value() { return String.valueOf(TURNS[picked]); }

        @Override
        public void set(String value) {
            picked = 0;
            for (int i = 0; i < TURNS.length; i++) if (String.valueOf(TURNS[i]).equals(value == null ? null : value.trim())) picked = i;
        }

        @Override public String summary(Context c) { return picks(c).get(picked); }

        @Override
        public List<String> picks(Context c) {
            return Arrays.asList(TURNS[0] + "°", TURNS[1] + "°", TURNS[2] + "°");
        }

        @Override public int picked() { return picked; }

        @Override
        public void pick(int i) {
            if (i >= 0 && i < TURNS.length) picked = i;
        }

        @Override public int turn() { return TURNS[picked]; }
    }
}
