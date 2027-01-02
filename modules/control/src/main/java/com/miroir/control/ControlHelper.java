package com.miroir.control;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Point;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs outside the app, as Android's shell user, started through the phone's own wireless debugging
 * by {@link WirelessDebugging}. It takes orders only from that connection, on standard input, and
 * ends with it: no port is opened and nothing stays behind.
 */
public final class ControlHelper {

    /** Anything printed before this is noise from starting up. */
    static final String HELLO = "MIROIR-HELPER-1\n";

    // Orders to the helper
    static final int TOUCH = 1, SCROLL = 2, TEXT = 3, KEY = 4, BUTTON = 5, RELEASE = 6;
    // What it sends back
    static final int FEATURES = 1, CLIP = 2;

    static final int MAX_TEXT = 1 << 20;
    // Longer text is pasted, as typing it key by key takes a while
    private static final int MAX_TYPED = 100;
    private static final long PASTE_MS = 500;
    private static final int ECHO_MS = 1000;

    private final DataOutputStream out;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object inputManager;
    private final Method inject;
    private final TouchState touches = new TouchState();
    private final KeyCharacterMap keys = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
    private ClipboardManager clipboard;
    private String lastClip;
    private boolean pasting, screenOff;
    private long restoredAt = -ECHO_MS;
    private ClipData beforePaste;
    private String autoRotate, userRotation;

    public static void main(String[] args) {
        // Only the protocol may go to the real output
        PrintStream real = new PrintStream(new FileOutputStream(FileDescriptor.out));
        System.setOut(System.err);
        try {
            Looper.prepareMainLooper();
            new ControlHelper(new DataOutputStream(new BufferedOutputStream(real))).start();
            Looper.loop();
        } catch (Throwable e) {
            e.printStackTrace();
        }
        System.exit(1);
    }

    private ControlHelper(DataOutputStream out) throws Exception {
        this.out = out;
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
            .getMethod("getService", String.class).invoke(null, Context.INPUT_SERVICE);
        inputManager = Class.forName("android.hardware.input.IInputManager$Stub")
            .getMethod("asInterface", IBinder.class).invoke(null, binder);
        inject = Class.forName("android.hardware.input.IInputManager")
            .getMethod("injectInputEvent", InputEvent.class, int.class);
        try {
            clipboard = openClipboard();
            lastClip = clipText();
            clipboard.addPrimaryClipChangedListener(this::onClip);
        } catch (Throwable e) {
            e.printStackTrace();
            clipboard = null;
        }
    }

    private void start() throws IOException {
        out.write(HELLO.getBytes(StandardCharsets.US_ASCII));
        List<String> features = new ArrayList<>();
        for (String f : new String[]{InputBackend.TOUCH, InputBackend.TEXT, InputBackend.KEYS, InputBackend.BACK,
                InputBackend.HOME, InputBackend.RECENTS, InputBackend.NOTIFICATIONS, InputBackend.VOLUME_UP,
                InputBackend.VOLUME_DOWN, InputBackend.ROTATE, InputBackend.POWER}) features.add(f);
        if (ScreenPower.isSupported()) features.add(InputBackend.SCREEN);
        if (clipboard != null) features.add(InputBackend.CLIPBOARD);
        send(FEATURES, String.join(",", features));
        Thread reader = new Thread(this::read, "Orders");
        reader.setDaemon(true);
        reader.start();
    }

    /** {@code op}, then the text's length in bytes and the text. */
    private synchronized void send(int op, String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        out.writeByte(op);
        out.writeInt(b.length);
        out.write(b);
        out.flush();
    }

    static String readText(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > MAX_TEXT) throw new IOException("Bad length");
        byte[] b = new byte[n];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    private void read() {
        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(FileDescriptor.in)));
        try {
            while (true) {
                int op = in.readUnsignedByte();
                switch (op) {
                    case TOUCH: {
                        int action = in.readByte(), pointer = in.readInt();
                        float x = in.readFloat(), y = in.readFloat();
                        run(() -> touch(action, pointer, x, y));
                        break;
                    }
                    case SCROLL: {
                        float x = in.readFloat(), y = in.readFloat(), dx = in.readFloat(), dy = in.readFloat();
                        run(() -> scroll(x, y, dx, dy));
                        break;
                    }
                    case TEXT:   { String s = readText(in); run(() -> text(s)); break; }
                    case KEY:    { String s = readText(in); run(() -> key(s)); break; }
                    case BUTTON: { String s = readText(in); run(() -> button(s)); break; }
                    case RELEASE: run(this::release); break;
                    default: throw new IOException("Unknown order " + op);
                }
            }
        } catch (IOException e) {
            // Miroir hung up or died: put everything back, then end
            run(() -> { release(); System.exit(0); });
        }
    }

    private interface Task { void run() throws Exception; }

    private void run(Task t) {
        main.post(() -> {
            try { t.run(); } catch (Exception e) { e.printStackTrace(); }
        });
    }

    private void inject(InputEvent event) throws Exception { inject.invoke(inputManager, event, 0); }

    // ---- Touch ----

    private static Object displayInfo() throws Exception {
        Object global = Class.forName("android.hardware.display.DisplayManagerGlobal").getMethod("getInstance").invoke(null);
        return global.getClass().getMethod("getDisplayInfo", int.class).invoke(global, 0);
    }

    private static int field(Object info, String name) throws Exception { return info.getClass().getField(name).getInt(info); }

    private static Point screen() throws Exception {
        Object info = displayInfo();
        return new Point(field(info, "logicalWidth"), field(info, "logicalHeight"));
    }

    private void touch(int action, int pointer, float x, float y) throws Exception {
        Point size = screen();
        MotionEvent e = touches.next(action, pointer, Math.min(size.x - 1, x * size.x), Math.min(size.y - 1, y * size.y),
            SystemClock.uptimeMillis());
        if (e != null) { inject(e); e.recycle(); }
    }

    private void scroll(float x, float y, float dx, float dy) throws Exception {
        Object info = displayInfo();
        int w = field(info, "logicalWidth"), h = field(info, "logicalHeight");
        // One wheel notch moves a list by about 64 dp
        float notch = 64 * field(info, "logicalDensityDpi") / 160f;
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
        p.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
        c.x = x * w;
        c.y = y * h;
        c.setAxisValue(MotionEvent.AXIS_VSCROLL, -dy * h / notch);
        c.setAxisValue(MotionEvent.AXIS_HSCROLL, dx * w / notch);
        long now = SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, new MotionEvent.PointerProperties[]{p},
            new MotionEvent.PointerCoords[]{c}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        inject(e);
        e.recycle();
    }

    /** Turns single finger changes into the touch events Android expects. */
    static final class TouchState {
        private final List<Integer> ids = new ArrayList<>();
        private final List<Float> xs = new ArrayList<>(), ys = new ArrayList<>();
        private long downMs;

        /** The event to send, or null if this finger isn't down. */
        MotionEvent next(int action, int pointer, float x, float y, long now) {
            int i = ids.indexOf(pointer);
            if (action == InputBackend.CANCEL) return i < 0 ? null : cancel(now);
            if (action == InputBackend.DOWN) {
                if (i >= 0 || ids.size() == 10) return null;
                if (ids.isEmpty()) downMs = now;
                ids.add(pointer); xs.add(x); ys.add(y);
                return event(ids.size() == 1 ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_POINTER_DOWN, ids.size() - 1, now);
            }
            if (i < 0) return null;
            xs.set(i, x);
            ys.set(i, y);
            if (action == InputBackend.MOVE) return event(MotionEvent.ACTION_MOVE, 0, now);
            MotionEvent e = event(ids.size() == 1 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_POINTER_UP, i, now);
            ids.remove(i); xs.remove(i); ys.remove(i);
            return e;
        }

        /** Ends the touch without pressing what's under it. */
        MotionEvent cancel(long now) {
            if (ids.isEmpty()) return null;
            MotionEvent e = event(MotionEvent.ACTION_CANCEL, 0, now);
            ids.clear(); xs.clear(); ys.clear();
            return e;
        }

        private MotionEvent event(int action, int index, long now) {
            int n = ids.size();
            MotionEvent.PointerProperties[] p = new MotionEvent.PointerProperties[n];
            MotionEvent.PointerCoords[] c = new MotionEvent.PointerCoords[n];
            for (int i = 0; i < n; i++) {
                p[i] = new MotionEvent.PointerProperties();
                // Browsers number mouse and touches freely, Android only takes small ids
                p[i].id = slot(i);
                p[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
                c[i] = new MotionEvent.PointerCoords();
                c[i].x = xs.get(i);
                c[i].y = ys.get(i);
                c[i].pressure = 1;
                c[i].size = 1;
            }
            return MotionEvent.obtain(downMs, now, action | index << MotionEvent.ACTION_POINTER_INDEX_SHIFT, n, p, c,
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        }

        private final List<Integer> slots = new ArrayList<>();

        private int slot(int i) {
            // Forget fingers that have lifted, then find this one's number
            for (int s = 0; s < slots.size(); s++) if (slots.get(s) != null && !ids.contains(slots.get(s))) slots.set(s, null);
            int at = slots.indexOf(ids.get(i));
            if (at >= 0) return at;
            at = slots.indexOf(null);
            if (at < 0) { slots.add(ids.get(i)); return slots.size() - 1; }
            slots.set(at, ids.get(i));
            return at;
        }
    }

    // ---- Keyboard ----

    private void press(int code, int meta) throws Exception {
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            inject(new KeyEvent(now, now, action, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
        }
    }

    private void text(String text) throws Exception {
        KeyEvent[] events = text.length() <= MAX_TYPED ? keys.getEvents(text.toCharArray()) : null;
        if (events != null) {
            for (KeyEvent e : events) inject(KeyEvent.changeTimeRepeat(e, SystemClock.uptimeMillis(), 0));
        } else if (clipboard != null) {
            paste(text);
        }
    }

    private final Runnable afterPaste = () -> {
        pasting = false;
        restoredAt = SystemClock.uptimeMillis();
        try {
            if (beforePaste != null) clipboard.setPrimaryClip(beforePaste);
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) clipboard.clearPrimaryClip();
        } catch (RuntimeException e) { e.printStackTrace(); }
        beforePaste = null;
    };

    /** Accents, emoji and other scripts have no keys, so they go through the clipboard, which is then put back. */
    private void paste(String text) throws Exception {
        if (pasting) main.removeCallbacks(afterPaste); else beforePaste = clipboard.getPrimaryClip();
        pasting = true;
        clipboard.setPrimaryClip(ClipData.newPlainText(null, text));
        press(KeyEvent.KEYCODE_PASTE, 0);
        main.postDelayed(afterPaste, PASTE_MS);
    }

    private void key(String name) throws Exception {
        int meta = 0;
        while (true) {
            if (name.startsWith("Control+")) meta |= KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
            else if (name.startsWith("Alt+")) meta |= KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON;
            else if (name.startsWith("Shift+")) meta |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
            else break;
            name = name.substring(name.indexOf('+') + 1);
        }
        int code = keyCode(name);
        if (code != KeyEvent.KEYCODE_UNKNOWN) press(code, meta);
    }

    /** Android's code for a key by its browser name. */
    static int keyCode(String name) {
        if (name.length() == 1) {
            char c = Character.toUpperCase(name.charAt(0));
            if (c >= 'A' && c <= 'Z') return KeyEvent.KEYCODE_A + c - 'A';
            if (c >= '0' && c <= '9') return KeyEvent.KEYCODE_0 + c - '0';
            return KeyEvent.KEYCODE_UNKNOWN;
        }
        if (name.matches("F([1-9]|1[0-2])")) return KeyEvent.KEYCODE_F1 + Integer.parseInt(name.substring(1)) - 1;
        switch (name) {
            case "Enter":      return KeyEvent.KEYCODE_ENTER;
            case "Backspace":  return KeyEvent.KEYCODE_DEL;
            case "Delete":     return KeyEvent.KEYCODE_FORWARD_DEL;
            case "Tab":        return KeyEvent.KEYCODE_TAB;
            case "Escape":     return KeyEvent.KEYCODE_ESCAPE;
            case "ArrowLeft":  return KeyEvent.KEYCODE_DPAD_LEFT;
            case "ArrowRight": return KeyEvent.KEYCODE_DPAD_RIGHT;
            case "ArrowUp":    return KeyEvent.KEYCODE_DPAD_UP;
            case "ArrowDown":  return KeyEvent.KEYCODE_DPAD_DOWN;
            case "Home":       return KeyEvent.KEYCODE_MOVE_HOME;
            case "End":        return KeyEvent.KEYCODE_MOVE_END;
            case "PageUp":     return KeyEvent.KEYCODE_PAGE_UP;
            case "PageDown":   return KeyEvent.KEYCODE_PAGE_DOWN;
            default:           return KeyEvent.KEYCODE_UNKNOWN;
        }
    }

    // ---- Buttons ----

    private void button(String name) throws Exception {
        switch (name) {
            case InputBackend.BACK:          press(KeyEvent.KEYCODE_BACK, 0); break;
            case InputBackend.HOME:          press(KeyEvent.KEYCODE_HOME, 0); break;
            case InputBackend.RECENTS:       press(KeyEvent.KEYCODE_APP_SWITCH, 0); break;
            case InputBackend.VOLUME_UP:     press(KeyEvent.KEYCODE_VOLUME_UP, 0); break;
            case InputBackend.VOLUME_DOWN:   press(KeyEvent.KEYCODE_VOLUME_DOWN, 0); break;
            case InputBackend.NOTIFICATIONS: shell("cmd statusbar expand-notifications"); break;
            case InputBackend.POWER:         setScreenOff(false); press(KeyEvent.KEYCODE_POWER, 0); break;
            case InputBackend.SCREEN:        setScreenOff(!screenOff); break;
            case InputBackend.ROTATE:        rotate(); break;
            case InputBackend.DPAD_UP:       press(KeyEvent.KEYCODE_DPAD_UP, 0); break;
            case InputBackend.DPAD_DOWN:     press(KeyEvent.KEYCODE_DPAD_DOWN, 0); break;
            case InputBackend.DPAD_LEFT:     press(KeyEvent.KEYCODE_DPAD_LEFT, 0); break;
            case InputBackend.DPAD_RIGHT:    press(KeyEvent.KEYCODE_DPAD_RIGHT, 0); break;
            case InputBackend.SELECT:        press(KeyEvent.KEYCODE_DPAD_CENTER, 0); break;
            case InputBackend.PLAY_PAUSE:    press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0); break;
            default: break;
        }
    }

    private static String shell(String command) throws Exception {
        Process p = new ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start();
        p.getOutputStream().close();
        byte[] b = new byte[4096];
        int n, all = 0;
        while (all < b.length && (n = p.getInputStream().read(b, all, b.length - all)) > 0) all += n;
        p.waitFor();
        return new String(b, 0, all, StandardCharsets.UTF_8).trim();
    }

    private void rotate() throws Exception {
        if (autoRotate == null) {
            userRotation = shell("settings get system user_rotation");
            autoRotate = shell("settings get system accelerometer_rotation");
        }
        int to = field(displayInfo(), "rotation") % 2 == 0 ? 1 : 0;
        shell("settings put system accelerometer_rotation 0; settings put system user_rotation " + to);
    }

    /** The shell command that puts both rotation settings back as they were before rotate(). */
    static String restoreRotation(String auto, String user) {
        String cmd = "";
        if (user != null && user.matches("\\d+")) cmd = "settings put system user_rotation " + user + "; ";
        return cmd + "settings put system accelerometer_rotation " + ("1".equals(auto) ? 1 : 0);
    }

    private void setScreenOff(boolean off) throws Exception {
        if (screenOff == off) return;
        ScreenPower.set(!off);
        screenOff = off;
    }

    /** Puts back what a viewer changed. */
    private void release() throws Exception {
        MotionEvent e = touches.cancel(SystemClock.uptimeMillis());
        if (e != null) inject(e);
        if (pasting) { main.removeCallbacks(afterPaste); afterPaste.run(); }
        setScreenOff(false);
        if (autoRotate != null) shell(restoreRotation(autoRotate, userRotation));
        autoRotate = userRotation = null;
    }

    // ---- Clipboard ----

    private static ClipboardManager openClipboard() throws Exception {
        Class<?> thread = Class.forName("android.app.ActivityThread");
        Object main = thread.getMethod("systemMain").invoke(null);
        Context system = (Context) thread.getMethod("getSystemContext").invoke(main);
        // Android checks that the caller's name goes with its user, which is the shell here
        Context shell = new ContextWrapper(system) {
            @Override public String getPackageName() { return "com.android.shell"; }
            @Override public String getOpPackageName() { return "com.android.shell"; }
            @Override public Context getApplicationContext() { return this; }
            @Override public String getAttributionTag() { return null; }
        };
        java.lang.reflect.Constructor<ClipboardManager> c =
            ClipboardManager.class.getDeclaredConstructor(Context.class, Handler.class);
        c.setAccessible(true);
        return c.newInstance(shell, new Handler(Looper.getMainLooper()));
    }

    /** The phone's clipboard as text; null if there is none, or it's a password or the like. */
    private String clipText() {
        ClipData clip = clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return null;
        ClipDescription d = clip.getDescription();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && d != null && d.getExtras() != null
                && d.getExtras().getBoolean("android.content.extra.IS_SENSITIVE")) return null;
        CharSequence text = clip.getItemAt(0).getText();
        return text != null ? text.toString() : null;
    }

    private void onClip() {
        if (pasting) return;
        try {
            String text = clipText();
            if (text == null || text.isEmpty() || text.length() > MAX_TEXT / 4) return;
            // The helper's own doing when the clipboard is put back, but copying the same text again counts
            if (text.equals(lastClip) && SystemClock.uptimeMillis() - restoredAt < ECHO_MS) return;
            lastClip = text;
            send(CLIP, text);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /** Turns the panel itself on or off, while the phone stays awake and keeps streaming. */
    static final class ScreenPower {
        private static final int OFF = 0, NORMAL = 2;

        static boolean isSupported() {
            try { return Build.VERSION.SDK_INT >= 35 ? displayPower() != null : token() != null; }
            catch (Throwable e) { e.printStackTrace(); return false; }
        }

        static void set(boolean on) throws Exception {
            if (Build.VERSION.SDK_INT >= 35) {
                Method m = displayPower();
                Object global = m.getDeclaringClass().getMethod("getInstance").invoke(null);
                // The second argument changed from a boolean to a display state
                m.invoke(global, 0, m.getParameterTypes()[1] == boolean.class ? (Object) on : (Object) (on ? 2 : 1));
                return;
            }
            Class.forName("android.view.SurfaceControl").getMethod("setDisplayPowerMode", IBinder.class, int.class)
                .invoke(null, token(), on ? NORMAL : OFF);
        }

        private static Method displayPower() throws Exception {
            for (Method m : Class.forName("android.hardware.display.DisplayManagerGlobal").getMethods()) {
                if (m.getName().equals("requestDisplayPower") && m.getParameterTypes().length == 2) return m;
            }
            return null;
        }

        private static IBinder token;

        // Those limits are for apps; this runs as the shell user, outside of them
        @android.annotation.SuppressLint({"BlockedPrivateApi", "PrivateApi"})
        private static IBinder token() throws Exception {
            if (token != null) return token;
            if (Build.VERSION.SDK_INT < 34) {
                return token = (IBinder) Class.forName("android.view.SurfaceControl").getMethod("getInternalDisplayToken").invoke(null);
            }
            // Android 14 moved this into the system server's own library
            Class<?> factory = Class.forName("com.android.internal.os.ClassLoaderFactory");
            ClassLoader loader = (ClassLoader) factory.getMethod("createClassLoader", String.class, String.class, String.class,
                    ClassLoader.class, int.class, boolean.class, String.class)
                .invoke(null, "/system/framework/services.jar", null, null, ClassLoader.getSystemClassLoader(), 0, true, null);
            Class<?> control = loader.loadClass("com.android.server.display.DisplayControl");
            Method load = Runtime.class.getDeclaredMethod("loadLibrary0", Class.class, String.class);
            load.setAccessible(true);
            load.invoke(Runtime.getRuntime(), control, "android_servers");
            long[] ids = (long[]) control.getMethod("getPhysicalDisplayIds").invoke(null);
            return token = (IBinder) control.getMethod("getPhysicalDisplayToken", long.class).invoke(null, ids[0]);
        }
    }
}
