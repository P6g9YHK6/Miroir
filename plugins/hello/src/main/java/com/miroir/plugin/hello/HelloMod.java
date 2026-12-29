package com.miroir.plugin.hello;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import com.miroir.core.Overlay;
import com.miroir.core.PluginContext;
import com.miroir.core.VideoMod;
import com.miroir.core.VideoStep;

/** A kind of video mod: each of its steps writes "Hello" at the picture's top left. */
final class HelloMod implements VideoMod {
    private final PluginContext context;

    HelloMod(PluginContext context) { this.context = context; }

    /** Settings, adb and logs know it by this: never change it once released. */
    @Override public String id() { return "hello"; }
    @Override public String label() { return "Hello"; }
    // Words live in the app's strings, looked up by name
    @Override public String name(Context c) { return context.text("plugin_hello_name"); }
    @Override public String hint(Context c) { return context.text("plugin_hello_hint"); }
    @Override public VideoStep step() { return new Hello(context.text("plugin_hello_words")); }

    /** One step. It has no settings, so its value is empty. */
    static final class Hello implements VideoStep {
        private final String words;
        private Bitmap bitmap;
        private int drawnSide;

        Hello(String words) { this.words = words; }

        @Override public String value() { return ""; }
        @Override public void set(String value) {}
        @Override public String summary(Context c) { return words; }
        @Override public boolean draws() { return true; }

        /** Only a new picture size needs a new drawing. */
        @Override public boolean changed(long nowMs) { return bitmap == null; }

        @Override
        public void draw(Overlay o, long nowMs) {
            int side = Math.min(o.width(), o.height());
            boolean fresh = bitmap == null || side != drawnSide;
            if (fresh) {
                drawnSide = side;
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(Color.WHITE);
                p.setTextSize(Math.max(12, side * .05f));
                p.setShadowLayer(p.getTextSize() / 8, 0, 0, Color.BLACK);
                Paint.FontMetrics fm = p.getFontMetrics();
                int w = (int) Math.ceil(p.measureText(words) + p.getTextSize() / 2);
                int h = (int) Math.ceil(fm.descent - fm.ascent + p.getTextSize() / 4);
                if (bitmap != null) bitmap.recycle();
                bitmap = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
                new Canvas(bitmap).drawText(words, p.getTextSize() / 4, -fm.ascent, p);
            }
            float margin = side * .03f;
            o.image(this, bitmap, fresh, margin, margin);
        }
    }
}
