package com.miroir.text;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import com.miroir.core.Overlay;
import com.miroir.core.VideoMod;
import com.miroir.core.VideoStep;

import java.util.Arrays;
import java.util.List;

/** Free words on the picture, in a corner: a name, a room, a note to viewers. */
public final class TextMod implements VideoMod {
    static final List<String> CORNERS = Arrays.asList("tl", "tr", "bl", "br"), SIZES = Arrays.asList("small", "medium", "large");
    /** The words' height as a share of the picture's short side, for each size */
    private static final float[] HEIGHTS = {.025f, .035f, .05f};

    @Override public String id() { return "text"; }
    @Override public String label() { return "Text"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "text_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "text_hint"); }
    @Override public VideoStep step() { return new Text(); }

    /** One text: "tl medium Front door", its corner and size, then the words. */
    static final class Text implements VideoStep {
        volatile int corner = 0, size = 1;
        volatile String words = "";
        private String drawn;
        private int drawnSide = -1, drawnSize = -1;
        private final Painter painter = new Painter();

        @Override public String value() { return (CORNERS.get(corner) + " " + SIZES.get(size) + " " + words).trim(); }

        @Override
        public void set(String value) {
            corner = 0;
            size = 1;
            String rest = value == null ? "" : value.trim();
            // The corner and size first, when given; the rest are the words
            for (int i = 0; i < 2; i++) {
                int sp = rest.indexOf(' ');
                String w = sp < 0 ? rest : rest.substring(0, sp);
                if (CORNERS.contains(w)) corner = CORNERS.indexOf(w);
                else if (SIZES.contains(w)) size = SIZES.indexOf(w);
                else break;
                rest = sp < 0 ? "" : rest.substring(sp + 1).trim();
            }
            words = rest;
        }

        @Override
        public String summary(Context c) {
            String where = picks(c).get(corner);
            return words.isEmpty() ? where : where + " · \"" + words + "\"";
        }

        @Override
        public List<String> picks(Context c) {
            return Arrays.asList(com.miroir.core.Words.get(c, "text_tl"), com.miroir.core.Words.get(c, "text_tr"),
                com.miroir.core.Words.get(c, "text_bl"), com.miroir.core.Words.get(c, "text_br"));
        }

        @Override public int picked() { return corner; }

        @Override
        public void pick(int i) {
            if (i >= 0 && i < 4) corner = i;
        }

        @Override
        public List<List<String>> rows(Context c) {
            return java.util.Collections.singletonList(Arrays.asList(com.miroir.core.Words.get(c, "text_size"),
                com.miroir.core.Words.get(c, "text_small"), com.miroir.core.Words.get(c, "text_medium"), com.miroir.core.Words.get(c, "text_large")));
        }

        @Override public int rowPicked(int row) { return size; }

        @Override
        public void rowPick(int row, int i) {
            if (i >= 0 && i < 3) size = i;
        }

        @Override public String words() { return words; }

        @Override
        public void words(String w) { words = w == null ? "" : w.replace('\n', ' ').trim(); }

        /** Words left empty draw nothing. */
        @Override public boolean draws() { return !words.isEmpty(); }

        @Override public boolean changed(long nowMs) { return !words.equals(drawn); }

        @Override
        public void draw(Overlay o, long nowMs) {
            String w = words;
            if (w.isEmpty()) return;
            int side = Math.min(o.width(), o.height());
            int s = size;
            boolean fresh = !w.equals(drawn) || side != drawnSide || s != drawnSize;
            if (fresh) {
                drawn = w;
                drawnSide = side;
                drawnSize = s;
                painter.paint(w, Math.max(12, side * HEIGHTS[s]));
            }
            Bitmap b = painter.bitmap;
            float margin = side * .03f;
            boolean right = corner % 2 == 1, top = corner < 2;
            o.image(this, b, fresh, right ? o.width() - margin - b.getWidth() : margin,
                top ? margin : o.height() - margin - b.getHeight());
        }
    }

    /** White words on a soft dark pill. Its picture is reused while the words and size stay. */
    private static final class Painter {
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        Bitmap bitmap;
        private Canvas canvas;

        Painter() {
            text.setColor(Color.WHITE);
            text.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            pill.setColor(Color.argb(150, 0, 0, 0));
        }

        void paint(String words, float textSize) {
            text.setTextSize(textSize);
            Paint.FontMetrics fm = text.getFontMetrics();
            float pad = textSize * .45f;
            int w = Math.max(1, (int) Math.ceil(text.measureText(words) + pad * 2));
            int h = Math.max(1, (int) Math.ceil(fm.descent - fm.ascent + pad * 1.2f));
            if (bitmap == null || bitmap.getWidth() != w || bitmap.getHeight() != h) {
                if (bitmap != null) bitmap.recycle();
                bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                canvas = new Canvas(bitmap);
            } else {
                bitmap.eraseColor(Color.TRANSPARENT);
            }
            box.set(0, 0, w, h);
            canvas.drawRoundRect(box, h / 2f, h / 2f, pill);
            canvas.drawText(words, pad, (h - (fm.descent - fm.ascent)) / 2f - fm.ascent, text);
        }
    }
}
