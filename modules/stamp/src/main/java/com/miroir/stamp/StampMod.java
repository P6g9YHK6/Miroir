package com.miroir.stamp;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import com.miroir.core.Mod;
import com.miroir.core.Overlay;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** The date and time in the bottom left corner of the picture, kept to the second. */
public final class StampMod implements Mod {
    private volatile boolean on;
    private long second = -1;
    private int shortSide;
    private final Painter painter = new Painter();

    @Override public String id() { return "stamp"; }
    @Override public String label() { return "Date stamp"; }
    @Override public String key() { return "timestamp"; }
    @Override public boolean on() { return on; }
    @Override public void set(boolean on) { this.on = on; second = -1; }
    @Override public long redrawMs() { return 500; }
    @Override public boolean changed(long nowMs) { return nowMs / 1000 != second; }

    @Override
    public void draw(Overlay o, long nowMs) {
        int side = Math.min(o.width(), o.height());
        boolean fresh = nowMs / 1000 != second || side != shortSide;
        if (fresh) {
            second = nowMs / 1000;
            shortSide = side;
            painter.paint(text(nowMs, Locale.getDefault(), TimeZone.getDefault()), side);
        }
        Bitmap b = painter.bitmap;
        float margin = side * .03f;
        o.image(this, b, fresh, margin, o.height() - margin - b.getHeight());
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
