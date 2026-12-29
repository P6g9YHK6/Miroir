package com.miroir.plugin.pixelate;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;

import com.miroir.core.Effect;
import com.miroir.core.Overlay;
import com.miroir.core.PluginContext;
import com.miroir.core.VideoMod;
import com.miroir.core.VideoStep;

/** An area of the picture in big blocks, each one color from its middle. */
final class PixelateMod implements VideoMod {
    /** Each block takes the color at its middle */
    static final String SHADER =
        "precision mediump float;\n"
        + "uniform sampler2D uPicture;\n"
        + "uniform vec2 uSize;\n"
        + "uniform float uBlock;\n"
        + "varying vec2 vUv;\n"
        + "void main() {\n"
        + "  vec2 cells = max(vec2(1.0), floor(uSize / uBlock));\n"
        + "  vec2 at = (floor(vUv * cells) + 0.5) / cells;\n"
        + "  gl_FragColor = vec4(texture2D(uPicture, at).rgb, 1.0);\n"
        + "}\n";

    private final PluginContext context;

    PixelateMod(PluginContext context) { this.context = context; }

    @Override public String id() { return "pixelate"; }
    @Override public String label() { return "Pixelate"; }
    @Override public String name(Context c) { return context.text("plugin_pixelate_name"); }
    @Override public String hint(Context c) { return context.text("plugin_pixelate_hint"); }
    @Override public VideoStep step() { return new Area(context); }

    /**
     * "left,top,right,bottom,block": the edges in percent as the crop takes them, what they leave
     * pixelated; the block in percent of the picture's shorter side.
     */
    static final class Area implements VideoStep {
        static final int MAX_EDGE = 95, MIN_BLOCK = 1, MAX_BLOCK = 20;
        static final int[] DEFAULT = {25, 25, 25, 25, 4};

        private final PluginContext context;
        private final Effect effect = new Effect(SHADER);
        private volatile int[] at = DEFAULT.clone();
        private Bitmap black;
        private static volatile boolean saidBlack;

        Area(PluginContext context) { this.context = context; }

        @Override
        public String value() {
            int[] a = at;
            return a[0] + "," + a[1] + "," + a[2] + "," + a[3] + "," + a[4];
        }

        @Override
        public void set(String value) {
            int[] a = parse(value);
            at = a != null ? a : DEFAULT.clone();
        }

        /** Five numbers that leave an area, or null. */
        static int[] parse(String value) {
            String[] p = value == null ? new String[0] : value.split(",");
            if (p.length != 5) return null;
            int[] a = new int[5];
            try {
                for (int i = 0; i < 5; i++) a[i] = Integer.parseInt(p[i].trim());
            } catch (NumberFormatException x) {
                return null;
            }
            for (int i = 0; i < 4; i++) if (a[i] < 0 || a[i] > MAX_EDGE) return null;
            if (a[0] + a[2] >= 100 || a[1] + a[3] >= 100) return null;
            if (a[4] < MIN_BLOCK || a[4] > MAX_BLOCK) return null;
            return a;
        }

        @Override
        public String summary(Context c) {
            int[] a = at;
            return context.text("plugin_pixelate_summary", (100 - a[0] - a[2]) + " %", (100 - a[1] - a[3]) + " %", a[4] + " %");
        }

        @Override public boolean draws() { return true; }

        /** The area in the picture's pixels: x, y, width, height. */
        static float[] rect(int[] a, float w, float h) {
            return new float[]{w * a[0] / 100f, h * a[1] / 100f, w * (100 - a[0] - a[2]) / 100f, h * (100 - a[1] - a[3]) / 100f};
        }

        @Override
        public void draw(Overlay o, long nowMs) {
            int[] a = at;
            float w = o.width(), h = o.height();
            float[] r = rect(a, w, h);
            effect.set("uBlock", Math.max(2f, Math.min(w, h) * a[4] / 100f));
            if (o.effect(effect, r[0], r[1], r[2], r[3])) return;
            // Where the app has no effects, the area is hidden all the same, and said once
            if (!saidBlack) com.miroir.core.ErrorReporter.get().warn(com.miroir.core.ErrorReporter.Source.CAMERA, "Pixelate: no picture effects here, its area is black");
            saidBlack = true;
            int bw = Math.max(1, Math.round(r[2])), bh = Math.max(1, Math.round(r[3]));
            boolean fresh = black == null || black.getWidth() != bw || black.getHeight() != bh;
            if (fresh) {
                black = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                black.eraseColor(Color.BLACK);
            }
            o.image(this, black, fresh, r[0], r[1]);
        }

        @Override public int[] levels() { return at.clone(); }

        /** An edge that would leave nothing is held where it leaves some; the block within its bounds. */
        @Override
        public void levels(int[] l) {
            if (l == null || l.length != 5) return;
            int[] a = at.clone();
            for (int i = 0; i < 4; i++) {
                if (l[i] == a[i]) continue;
                int most = Math.min(MAX_EDGE, 99 - a[(i + 2) % 4]);
                a[i] = Math.max(0, Math.min(most, l[i]));
            }
            a[4] = Math.max(MIN_BLOCK, Math.min(MAX_BLOCK, l[4]));
            at = a;
        }

        @Override
        public String[] levelNames(Context c) {
            return new String[]{context.text("plugin_pixelate_left"), context.text("plugin_pixelate_top"),
                context.text("plugin_pixelate_right"), context.text("plugin_pixelate_bottom"), context.text("plugin_pixelate_block")};
        }

        @Override public int levelMin() { return 0; }
        @Override public int levelMax() { return MAX_EDGE; }
        @Override public String levelText(int v) { return v + " %"; }
        @Override public String levelEnd(int v) { return v + " %"; }
    }
}
