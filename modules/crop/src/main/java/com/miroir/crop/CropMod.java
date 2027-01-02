package com.miroir.crop;

import android.content.Context;

import com.miroir.core.VideoMod;
import com.miroir.core.VideoStep;

/**
 * Edges cut off everything before it in the chain (the screen, and what steps drew over it), in
 * percent as the phone is turned now; steps after it draw on the part left. The stream is sized by
 * what all the crops leave. First in the chain it costs nothing more than the screen alone.
 */
public final class CropMod implements VideoMod {
    /** Most that one edge may take, and least that may be left across and down. */
    static final int MAX_EDGE = 90, MIN_LEFT = 10;

    @Override public String id() { return "crop"; }
    @Override public String label() { return "Crop"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "crop_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "crop_hint"); }
    @Override public VideoStep step() { return new Edges(); }

    /** "left,top,right,bottom" in percent, as adb sends it; "off", "none" or "0" cuts nothing. */
    static final class Edges implements VideoStep {
        private volatile int[] edges = new int[4];

        @Override public String value() {
            int[] e = edges;
            return e[0] + "," + e[1] + "," + e[2] + "," + e[3];
        }

        @Override
        public void set(String value) {
            int[] e = parse(value);
            edges = e != null ? e : new int[4];
        }

        @Override
        public boolean takes(String value) {
            if (value == null) return false;
            String v = value.trim().toLowerCase(java.util.Locale.ROOT);
            return v.equals("off") || v.equals("none") || v.equals("0") || parse(v) != null;
        }

        /** Four percents that leave enough across and down, or null. */
        static int[] parse(String value) {
            String[] p = value == null ? new String[0] : value.split(",");
            if (p.length != 4) return null;
            int[] e = new int[4];
            try {
                for (int i = 0; i < 4; i++) e[i] = Integer.parseInt(p[i].trim());
            } catch (NumberFormatException x) {
                return null;
            }
            for (int v : e) if (v < 0 || v > MAX_EDGE) return null;
            if (100 - e[0] - e[2] < MIN_LEFT || 100 - e[1] - e[3] < MIN_LEFT) return null;
            return e;
        }

        @Override
        public String summary(Context c) {
            String[] names = levelNames(c);
            int[] e = edges;
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                if (e[i] == 0) continue;
                if (b.length() > 0) b.append(", ");
                b.append(names[i]).append(' ').append(levelText(e[i]));
            }
            return b.length() == 0 ? com.miroir.core.Words.get(c, "crop_nothing") : b.toString();
        }

        @Override
        public float[] crop() {
            int[] e = edges;
            if (e[0] == 0 && e[1] == 0 && e[2] == 0 && e[3] == 0) return null;
            return new float[]{e[0] / 100f, e[1] / 100f, e[2] / 100f, e[3] / 100f};
        }

        @Override public int[] levels() { return edges.clone(); }

        /** A changed edge that would leave too little is held where it still leaves enough. */
        @Override
        public void levels(int[] l) {
            if (l == null || l.length != 4) return;
            int[] e = edges.clone();
            for (int i = 0; i < 4; i++) {
                if (l[i] == e[i]) continue;
                int most = Math.min(MAX_EDGE, 100 - MIN_LEFT - e[(i + 2) % 4]);
                e[i] = Math.max(0, Math.min(most, l[i]));
            }
            edges = e;
        }

        @Override
        public String[] levelNames(Context c) {
            return new String[]{com.miroir.core.Words.get(c, "crop_left"), com.miroir.core.Words.get(c, "crop_top"),
                com.miroir.core.Words.get(c, "crop_right"), com.miroir.core.Words.get(c, "crop_bottom")};
        }

        @Override public int levelMin() { return 0; }
        @Override public int levelMax() { return MAX_EDGE; }
        @Override public String levelText(int v) { return v + " %"; }
        @Override public String levelEnd(int v) { return v + " %"; }
    }
}
