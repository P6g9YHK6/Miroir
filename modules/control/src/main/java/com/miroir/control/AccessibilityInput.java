package com.miroir.control;

import com.miroir.core.ErrorReporter;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.InputMethod;
import android.annotation.TargetApi;
import android.graphics.Path;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Basic remote control through Android's accessibility permission. It looks at nothing on screen
 * beyond the text field being typed in, and, only with the front-app switch on, the app title in
 * front ({@link FrontApp}). It does nothing else unless {@link ControlSession} passes it a viewer's input.
 */
@TargetApi(Build.VERSION_CODES.N)
public class AccessibilityInput extends AccessibilityService implements InputBackend {

    private static final List<String> FEATURES = Arrays.asList(
        TOUCH, TEXT, BACK, HOME, RECENTS, NOTIFICATIONS, VOLUME_UP, VOLUME_DOWN);

    // A step that only moves a finger shouldn't hold back the next one for long
    private static final long MIN_STEP_MS = 4, MAX_STEP_MS = 40, MIN_TAP_MS = 30, SCROLL_MS = 120;

    private static volatile AccessibilityInput instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final GestureQueue queue = new GestureQueue();
    private final Map<Integer, GestureDescription.StrokeDescription> strokes = new HashMap<>();
    private boolean busy;
    private long lastStepMs;
    private float scrollX, scrollY, scrollDx, scrollDy;
    // Android masks a password field's text, so what was typed into it is kept here
    private AccessibilityNodeInfo passwordField;
    private String password = "";

    /** The running service, or null while the user hasn't turned it on. */
    static InputBackend get() { return instance; }

    /** The package of the app in front, or null; asked only by {@link FrontApp}. */
    static CharSequence frontPackage() {
        AccessibilityInput s = instance;
        AccessibilityNodeInfo root = s != null ? s.getRootInActiveWindow() : null;
        return root != null ? root.getPackageName() : null;
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        InputSources.changed();
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        gone();
        return super.onUnbind(intent);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}

    @Override
    public void onDestroy() {
        gone();
        super.onDestroy();
    }

    private void gone() {
        if (instance != this) return;
        instance = null;
        InputSources.changed();
    }

    @Override public List<String> features() { return FEATURES; }

    // ---- Touch ----

    private DisplayMetrics screen() {
        DisplayMetrics m = new DisplayMetrics();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(m);
        return m;
    }

    private static float at(float fraction, int size) {
        return Math.max(0, Math.min(size - 1, fraction * size));
    }

    @Override
    public void touch(int action, int pointer, float x, float y) {
        DisplayMetrics m = screen();
        queue.add(action, pointer, at(x, m.widthPixels), at(y, m.heightPixels), SystemClock.uptimeMillis());
        step();
    }

    @Override
    public void scroll(float x, float y, float dx, float dy) {
        scrollX = x;
        scrollY = y;
        scrollDx += dx;
        scrollDy += dy;
        step();
    }

    private void step() {
        if (busy) return;
        if (queue.isIdle() && (scrollDx != 0 || scrollDy != 0)) { scrollStep(); return; }
        // Before Android 8 a gesture can't be continued, so it's sent whole once the fingers lift
        List<GestureQueue.Stroke> step = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? queue.next() : wholeGesture();
        if (step == null) return;
        long now = SystemClock.uptimeMillis();
        long since = Math.max(MIN_STEP_MS, Math.min(MAX_STEP_MS, now - lastStepMs));
        lastStepMs = now;
        GestureDescription.Builder gesture = new GestureDescription.Builder();
        try {
            for (GestureQueue.Stroke s : step) {
                Path path = new Path();
                path.moveTo(s.points.get(0), s.points.get(1));
                for (int i = 2; i < s.points.size(); i += 2) path.lineTo(s.points.get(i), s.points.get(i + 1));
                long ms = s.starts && s.ends ? Math.max(MIN_TAP_MS, s.lastMs - s.firstMs) : s.starts ? MIN_STEP_MS : since;
                gesture.addStroke(stroke(s, path, ms));
            }
            dispatch(gesture.build());
        } catch (IllegalArgumentException | IllegalStateException e) {
            ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "Touch not sent: " + e.getMessage());
            reset();
        }
    }

    private GestureDescription.StrokeDescription stroke(GestureQueue.Stroke s, Path path, long ms) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return new GestureDescription.StrokeDescription(path, 0, Math.min(ms, GestureDescription.getMaxGestureDuration()));
        }
        GestureDescription.StrokeDescription before = strokes.remove(s.pointer);
        GestureDescription.StrokeDescription next = before == null
            ? new GestureDescription.StrokeDescription(path, 0, ms, !s.ends)
            : before.continueStroke(path, 0, ms, !s.ends);
        if (!s.ends) strokes.put(s.pointer, next);
        return next;
    }

    private final java.util.ArrayList<GestureQueue.Stroke> collected = new java.util.ArrayList<>();

    /** Android 7: collects each finger's steps until all have lifted. */
    private List<GestureQueue.Stroke> wholeGesture() {
        for (List<GestureQueue.Stroke> part; (part = queue.next()) != null; ) {
            for (GestureQueue.Stroke s : part) {
                GestureQueue.Stroke open = null;
                for (GestureQueue.Stroke c : collected) if (c.pointer == s.pointer && !c.ends) open = c;
                if (open == null) {
                    collected.add(s);
                } else {
                    open.points.addAll(s.points.subList(2, s.points.size()));
                    open.ends = s.ends;
                    if (s.lastMs > 0) open.lastMs = s.lastMs;
                }
            }
            if (queue.isIdle()) break;
        }
        if (collected.isEmpty()) return null;
        for (GestureQueue.Stroke c : collected) if (!c.ends) return null;
        List<GestureQueue.Stroke> done = new java.util.ArrayList<>(
            collected.subList(0, Math.min(collected.size(), GestureDescription.getMaxStrokeCount())));
        collected.clear();
        return done;
    }

    /** The wheel becomes a short swipe, kept away from the edges so it can't trigger Back or Home. */
    private void scrollStep() {
        DisplayMetrics m = screen();
        float dx = Math.max(-0.35f, Math.min(0.35f, scrollDx)), dy = Math.max(-0.35f, Math.min(0.35f, scrollDy));
        scrollDx = scrollDy = 0;
        float x0 = inside(scrollX, -dx), y0 = inside(scrollY, -dy);
        Path path = new Path();
        path.moveTo(x0 * m.widthPixels, y0 * m.heightPixels);
        path.lineTo((x0 - dx) * m.widthPixels, (y0 - dy) * m.heightPixels);
        dispatch(new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path, 0, SCROLL_MS)).build());
    }

    /** A start from which moving by {@code by} stays within the middle 80% of the screen. */
    static float inside(float start, float by) {
        float min = Math.max(0.1f, 0.1f - by), max = Math.min(0.9f, 0.9f - by);
        return Math.max(min, Math.min(max, start));
    }

    private void dispatch(GestureDescription gesture) {
        busy = true;
        boolean sent = dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { busy = false; step(); }
            // Someone touched the phone itself: this gesture is over, wait for a new one
            @Override public void onCancelled(GestureDescription g) { reset(); }
        }, main);
        if (!sent) reset();
    }

    private void reset() {
        busy = false;
        queue.clear();
        strokes.clear();
        collected.clear();
        scrollDx = scrollDy = 0;
    }

    @Override
    public void release() {
        // Lifting a finger where it is could press what's under it, so the gesture is cancelled
        // instead: a new one always cancels what is still running
        boolean held = !strokes.isEmpty();
        reset();
        password = "";
        passwordField = null;
        if (held) {
            Path path = new Path();
            path.moveTo(0, 0);
            dispatch(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 1)).build());
        }
    }

    // ---- Text ----

    @Override
    public void text(String text) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InputMethod.AccessibilityInputConnection c = connection();
            if (c != null) { c.commitText(text, 1, null); return; }
        }
        edit(text, 0);
    }

    @Override
    public void key(String name) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && keyOnConnection(name)) return;
        if (name.equals("Backspace")) edit("", 1);
        else if (name.equals("Enter")) enter();
    }

    /** Whether a text field is ready to take any character. */
    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    static boolean canType() {
        AccessibilityInput a = instance;
        return a != null && a.connection() != null;
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private InputMethod.AccessibilityInputConnection connection() {
        InputMethod im = getInputMethod();
        return im != null && im.getCurrentInputStarted() ? im.getCurrentInputConnection() : null;
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private boolean keyOnConnection(String name) {
        InputMethod.AccessibilityInputConnection c = connection();
        if (c == null) return false;
        int code;
        switch (name) {
            case "Enter": {
                EditorInfo info = getInputMethod().getCurrentInputEditorInfo();
                int options = info != null ? info.imeOptions : 0;
                int action = options & EditorInfo.IME_MASK_ACTION;
                if ((options & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0
                        && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
                    c.performEditorAction(action);
                    return true;
                }
                code = KeyEvent.KEYCODE_ENTER;
                break;
            }
            case "Backspace":  code = KeyEvent.KEYCODE_DEL; break;
            case "Delete":     code = KeyEvent.KEYCODE_FORWARD_DEL; break;
            case "ArrowLeft":  code = KeyEvent.KEYCODE_DPAD_LEFT; break;
            case "ArrowRight": code = KeyEvent.KEYCODE_DPAD_RIGHT; break;
            case "ArrowUp":    code = KeyEvent.KEYCODE_DPAD_UP; break;
            case "ArrowDown":  code = KeyEvent.KEYCODE_DPAD_DOWN; break;
            default: return true;
        }
        c.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        c.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        return true;
    }

    private AccessibilityNodeInfo focusedField() {
        AccessibilityNodeInfo node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        return node != null && node.refresh() && node.isEditable() ? node : null;
    }

    /** Replaces the selection, or {@code deleteBefore} characters before the cursor, with {@code insert}. */
    private void edit(String insert, int deleteBefore) {
        AccessibilityNodeInfo node = focusedField();
        if (node == null) return;
        boolean hint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText();
        String old = node.getText() == null || hint ? "" : node.getText().toString();
        int start = node.getTextSelectionStart(), end = node.getTextSelectionEnd();
        if (node.isPassword()) {
            if (!node.equals(passwordField) || password.length() != old.length()) password = "";
            passwordField = node;
            old = password;
            start = end = old.length();
        }
        Edit e = Edit.of(old, start, end, insert, deleteBefore);
        if (node.isPassword()) password = e.text;
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, e.text);
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return;
        Bundle cursor = new Bundle();
        cursor.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, e.cursor);
        cursor.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, e.cursor);
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, cursor);
    }

    private void enter() {
        AccessibilityNodeInfo node = focusedField();
        if (node == null) return;
        if (node.isMultiLine()) edit("\n", 0);
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
        }
    }

    /** A text field's content and cursor after an edit. */
    static final class Edit {
        final String text;
        final int cursor;
        private Edit(String text, int cursor) { this.text = text; this.cursor = cursor; }

        static Edit of(String old, int selStart, int selEnd, String insert, int deleteBefore) {
            int from = Math.min(selStart, selEnd), to = Math.max(selStart, selEnd);
            // No known cursor: type at the end
            if (from < 0 || to > old.length()) from = to = old.length();
            if (from == to) {
                for (int i = 0; i < deleteBefore && from > 0; i++) from = old.offsetByCodePoints(from, -1);
            }
            return new Edit(old.substring(0, from) + insert + old.substring(to), from + insert.length());
        }
    }

    // ---- Buttons ----

    @Override
    public void button(String name) {
        switch (name) {
            case BACK:          performGlobalAction(GLOBAL_ACTION_BACK); break;
            case HOME:          performGlobalAction(GLOBAL_ACTION_HOME); break;
            case RECENTS:       performGlobalAction(GLOBAL_ACTION_RECENTS); break;
            case NOTIFICATIONS: performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS); break;
            case VOLUME_UP:     volume(AudioManager.ADJUST_RAISE); break;
            case VOLUME_DOWN:   volume(AudioManager.ADJUST_LOWER); break;
            case DPAD_UP:       dpad(View.FOCUS_UP, 16); break;
            case DPAD_DOWN:     dpad(View.FOCUS_DOWN, 17); break;
            case DPAD_LEFT:     dpad(View.FOCUS_LEFT, 18); break;
            case DPAD_RIGHT:    dpad(View.FOCUS_RIGHT, 19); break;
            case SELECT:        select(); break;
            case PLAY_PAUSE:    media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); break;
            default: break;
        }
    }

    /**
     * A TV remote's arrow. Android 13 lets this service press it (GLOBAL_ACTION_DPAD_*, 16 to 20);
     * before that, the focus moves to the next item that way, as the arrow would.
     */
    private void dpad(int direction, int globalAction) {
        if (Build.VERSION.SDK_INT >= 33) { performGlobalAction(globalAction); return; }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        AccessibilityNodeInfo focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        AccessibilityNodeInfo next = focus != null ? focus.focusSearch(direction) : firstFocusable(root);
        if (next != null) next.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
    }

    /** The remote's OK: clicks what has the focus, or the nearest thing around it that can be clicked. */
    private void select() {
        if (Build.VERSION.SDK_INT >= 33) { performGlobalAction(20); return; }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        for (AccessibilityNodeInfo n = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT); n != null; n = n.getParent()) {
            if (n.isClickable()) { n.performAction(AccessibilityNodeInfo.ACTION_CLICK); return; }
        }
    }

    private static AccessibilityNodeInfo firstFocusable(AccessibilityNodeInfo node) {
        java.util.ArrayDeque<AccessibilityNodeInfo> queue = new java.util.ArrayDeque<>();
        queue.add(node);
        while (!queue.isEmpty()) {
            AccessibilityNodeInfo n = queue.poll();
            if (n.isFocusable() && n.isVisibleToUser()) return n;
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo child = n.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return null;
    }

    /** A media key, to whichever app is playing: no permission needed for that. */
    private void media(int code) {
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    private void volume(int direction) {
        ((AudioManager) getSystemService(AUDIO_SERVICE)).adjustSuggestedStreamVolume(
            direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
    }
}
