package com.miroir;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * A frame rate as typed, which may be below one frame a second for e-ink viewers: 0.2 is a
 * frame every 5 s. Kept in hundredths of a frame per second, so 0.01 (a frame every 100 s) to
 * 120 fit in an int without rounding what was typed.
 */
final class FrameRate {
    private FrameRate() {}

    static final int MIN_CENTI = 1, MAX_CENTI = MainActivity.MAX_FPS * 100;

    /**
     * Hundredths of a frame per second for what was typed ("0.2", "0,2", "24", "0.5 fps"), or
     * -1 when it isn't a number from 0.01 to 120. One and above is rounded to a whole number.
     */
    static int parse(String typed) {
        if (typed == null) return -1;
        String s = typed.trim().toLowerCase(Locale.ROOT).replace("fps", "").trim().replace(',', '.');
        if (s.isEmpty()) return -1;
        BigDecimal v;
        try {
            v = new BigDecimal(s);
        } catch (NumberFormatException e) {
            return -1;
        }
        if (v.compareTo(BigDecimal.ONE) >= 0) v = v.setScale(0, RoundingMode.HALF_UP);
        int centi;
        try {
            centi = v.movePointRight(2).setScale(0, RoundingMode.HALF_UP).intValueExact();
        } catch (ArithmeticException e) {
            return -1;
        }
        return centi >= MIN_CENTI && centi <= MAX_CENTI ? centi : -1;
    }

    /** The time between frames for a rate below one a second, in milliseconds. */
    static int frameMs(int centi) {
        return Math.round(100_000f / Math.max(MIN_CENTI, centi));
    }

    /** The rate a time between frames gives, in hundredths, as it was typed. */
    static int centi(int frameMs) {
        return Math.max(MIN_CENTI, Math.round(100_000f / Math.max(1, frameMs)));
    }

    /** "0.2", "0.25", "24": two decimals at most, none when whole, in the phone's language. */
    static String text(int centi, Locale locale) {
        DecimalFormat f = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(locale));
        return f.format(centi / 100.0);
    }

    /** Seconds between frames, "5" or "3.3", in the phone's language. */
    static String seconds(int frameMs, Locale locale) {
        DecimalFormat f = new DecimalFormat("0.#", DecimalFormatSymbols.getInstance(locale));
        return f.format(frameMs / 1000.0);
    }
}
