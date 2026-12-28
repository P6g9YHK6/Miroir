package com.miroir.control;

import android.os.Build;

/**
 * The two ways Miroir can act on the phone. Each has its own permission, setup and lifetime and
 * knows nothing of the other, so either one is enough. With both on, wireless debugging is used as
 * it can do more, and accessibility takes over if it stops.
 */
final class InputSources {

    private static volatile Runnable listener, screenListener;

    private InputSources() {}

    interface CopyListener { void copied(String text); }

    private static volatile CopyListener copyListener;

    /** What input goes through now, or null when neither is on. */
    static InputBackend active() {
        InputBackend wireless = WirelessDebugging.input(), accessibility = accessibility();
        if (wireless == null) return accessibility;
        // It can put any character in a text field, while the helper has to borrow the clipboard
        return accessibility != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            ? new Both(wireless, accessibility, AccessibilityInput::canType) : wireless;
    }

    static InputBackend accessibility() {
        // The class can't load before Android 7
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N ? AccessibilityInput.get() : null;
    }

    static void setListener(Runnable r) { listener = r; }

    /** For the main screen, which shows what's on; called on the main thread. */
    static void setScreenListener(Runnable r) { screenListener = r; }

    /** Either source was turned on or off. */
    static void changed() {
        Runnable r = listener;
        if (r != null) r.run();
        Runnable s = screenListener;
        if (s != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(s);
    }

    /**
     * Turned on in Android's settings. Right after Miroir is installed or updated, Android takes a
     * moment to connect it again, and it's on all the same.
     */
    /** The service as the app declares it: its name is what Android keeps turned on. */
    static volatile Class<? extends AccessibilityInput> service = AccessibilityInput.class;

    static boolean accessibilityEnabled(android.content.Context c) {
        if (accessibility() != null) return true;
        String on = android.provider.Settings.Secure.getString(c.getContentResolver(),
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (on == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        String me = new android.content.ComponentName(c, service).flattenToString();
        for (String s : on.split(":")) {
            android.content.ComponentName n = android.content.ComponentName.unflattenFromString(s);
            if (n != null && me.equals(n.flattenToString())) return true;
        }
        return false;
    }

    static void setCopyListener(CopyListener l) { copyListener = l; }

    /** Something was copied on the phone. */
    static void copied(String text) {
        CopyListener l = copyListener;
        if (l != null) l.copied(text);
    }

    /**
     * With both on, typing into a text field goes through accessibility and the rest through wireless
     * debugging. All of it, not just accents, or letters taking different ways could swap places.
     */
    static final class Both implements InputBackend {
        interface Field { boolean isFocused(); }

        private final InputBackend wireless, accessibility;
        private final Field field;

        Both(InputBackend wireless, InputBackend accessibility, Field field) {
            this.wireless = wireless;
            this.accessibility = accessibility;
            this.field = field;
        }

        @Override public java.util.List<String> features() { return wireless.features(); }
        @Override public void touch(int action, int pointer, float x, float y) { wireless.touch(action, pointer, x, y); }
        @Override public void scroll(float x, float y, float dx, float dy) { wireless.scroll(x, y, dx, dy); }
        @Override public void button(String name) { wireless.button(name); }
        @Override public void release() { wireless.release(); accessibility.release(); }

        @Override public void text(String text) { (field.isFocused() ? accessibility : wireless).text(text); }

        @Override public void key(String name) {
            boolean editing = name.matches("Enter|Backspace|Delete|Arrow(Left|Right|Up|Down)");
            (editing && field.isFocused() ? accessibility : wireless).key(name);
        }
    }
}
