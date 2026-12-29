package com.miroir.stamp;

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

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** The date and time on the picture, kept to the second: in a corner, after words when given. */
public final class StampMod implements VideoMod {
    static final String[] CORNERS = {"bl", "br", "tl", "tr"};

    @Override public String id() { return "stamp"; }
    @Override public String label() { return "Date stamp"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "stamp_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "stamp_hint"); }
    @Override public VideoStep step() { return new Stamp(); }

    /** One stamp: "br", or "tl Front door" for words before the date. */
    static final class Stamp implements VideoStep {
        private volatile String corner = "bl", words = "";
        private long second = -1;
        private int shortSide;
        private String drawn;
        private final Painter painter = new Painter();

        @Override public String value() { return words.isEmpty() ? corner : corner + " " + words; }

        @Override
        public void set(String value) {
            String v = value == null ? "" : value.trim();
            int sp = v.indexOf(' ');
            String c = sp < 0 ? v : v.substring(0, sp);
            corner = java.util.Arrays.asList(CORNERS).contains(c) ? c : "bl";
            words = sp < 0 ? "" : v.substring(sp + 1).trim();
            second = -1;
        }

        @Override
        public String summary(Context c) {
            String where = picks(c).get(picked());
            return words.isEmpty() ? where : where + " · \"" + words + "\"";
        }

        @Override
        public java.util.List<String> picks(Context c) {
            return java.util.Arrays.asList(com.miroir.core.Words.get(c, "stamp_bl"), com.miroir.core.Words.get(c, "stamp_br"),
                com.miroir.core.Words.get(c, "stamp_tl"), com.miroir.core.Words.get(c, "stamp_tr"));
        }

        @Override public int picked() { return java.util.Arrays.asList(CORNERS).indexOf(corner); }

        @Override
        public void pick(int i) {
            if (i >= 0 && i < CORNERS.length) corner = CORNERS[i];
        }

        @Override public String words() { return words; }

        @Override
        public void words(String w) {
            words = w == null ? "" : w.replace('\n', ' ').trim();
            second = -1;
        }

        @Override public boolean draws() { return true; }
        @Override public long redrawMs() { return 500; }
        @Override public boolean changed(long nowMs) { return nowMs / 1000 != second; }

        @Override
        public void draw(Overlay o, long nowMs) {
            int side = Math.min(o.width(), o.height());
            String w = words;
            boolean fresh = nowMs / 1000 != second || side != shortSide || !w.equals(drawn);
            if (fresh) {
                second = nowMs / 1000;
                shortSide = side;
                drawn = w;
                String date = text(nowMs, Locale.getDefault(), TimeZone.getDefault());
                painter.paint(w.isEmpty() ? date : w + "  " + date, side);
            }
            Bitmap b = painter.bitmap;
            float margin = side * .03f;
            boolean right = corner.endsWith("r"), top = corner.startsWith("t");
            o.image(this, b, fresh, right ? o.width() - margin - b.getWidth() : margin,
                top ? margin : o.height() - margin - b.getHeight());
        }
    }

    private static DateFormat format;
    private static Locale formatLocale;
    private static TimeZone formatZone;

    /** The stamp's words: the date and the time, the phone's way. */
    public static synchronized String text(long ms, Locale locale, TimeZone zone) {
        // Kept while the phone's language and time zone stay: it's asked every second
        if (format == null || !locale.equals(formatLocale) || !zone.equals(formatZone)) {
            format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM, locale);
            format.setTimeZone(zone);
            formatLocale = locale;
            formatZone = zone;
        }
        return format.format(new Date(ms));
    }

    /** White words on a soft dark pill, sized to the picture's short side. Its picture is reused while the size stays. */
    private static final class Painter {
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        Bitmap bitmap;
        private Canvas canvas;

        Painter() {
            text.setColor(Color.WHITE);
            text.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            pill.setColor(Color.argb(150, 0, 0, 0));
        }

        void paint(String words, int shortSide) {
            text.setTextSize(Math.max(14, shortSide * .035f));
            Paint.FontMetrics fm = text.getFontMetrics();
            float pad = text.getTextSize() * .45f;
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
