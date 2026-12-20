package com.miroir;

import static org.junit.Assert.assertEquals;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckPreset;
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResult.AccessibilityCheckResultType;
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityHierarchyCheck;
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityHierarchyCheckResult;
import com.google.android.apps.common.testing.accessibility.framework.uielement.AccessibilityHierarchyAndroid;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** What ACCESSIBILITY.md promises about the app, as far as a computer can check it. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w411dp-h6000dp")
public class AccessibilityTest {

    private static final int[] THEMES = {R.style.Theme_Miroir, R.style.Theme_Miroir_Black, R.style.Theme_Miroir_HighContrast,
        R.style.Theme_Miroir_Light, R.style.Theme_Miroir_You, R.style.Theme_Miroir_You_Light};

    /** What's drawn on what. WCAG AA asks for 4.5 for text of this size. */
    private static final int[][] PAIRS = {
        {R.attr.appText, R.attr.appBackground}, {R.attr.appText, R.attr.appSurface}, {R.attr.appText, R.attr.appSurfaceAlt},
        {R.attr.appTextMuted, R.attr.appBackground}, {R.attr.appTextMuted, R.attr.appSurface},
        {R.attr.appTextHint, R.attr.appBackground}, {R.attr.appTextHint, R.attr.appSurface},
        {R.attr.appPrimary, R.attr.appBackground}, {R.attr.appPrimary, R.attr.appSurface},
        {R.attr.appOnPrimary, R.attr.appPrimary}, {R.attr.appOnPrimary, R.attr.appBad},
        {R.attr.appGood, R.attr.appSurface}, {R.attr.appBad, R.attr.appSurface}, {R.attr.appBad, R.attr.appSurfaceAlt},
    };

    @Test
    public void textStandsOutInEveryTheme() {
        List<String> problems = new ArrayList<>();
        for (int theme : THEMES) {
            Context ctx = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), theme);
            for (int[] pair : PAIRS) {
                double contrast = contrast(color(ctx, pair[0]), color(ctx, pair[1]));
                if (contrast < 4.5) problems.add(String.format(Locale.ROOT, "%s: %s on %s is %.2f", name(ctx, theme),
                    name(ctx, pair[0]), name(ctx, pair[1]), contrast));
            }
        }
        none(problems);
    }

    @Test
    public void mainScreenIsUsableWithTalkBackAndBigFingers() { checkScreen(MainActivity.class); }

    @Test
    public void setupScreenIsUsableWithTalkBackAndBigFingers() { checkScreen(ControlSetupActivity.class); }

    /** Android's largest text size, in every language, on a narrow phone. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = 34, fontScale = 2f)
    public void doubleSizeTextFitsTheButtons() { checkButtonTexts(); }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void textFitsTheButtons() { checkButtonTexts(); }

    private static void checkButtonTexts() {
        Set<String> problems = new java.util.TreeSet<>();
        for (String language : ViewerPage.LANGUAGES) {
            RuntimeEnvironment.setQualifiers(language.replace("-", "-r") + "-w360dp-h6000dp-xhdpi");
            ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
            ViewGroup root = controller.get().findViewById(android.R.id.content);
            List<View> all = new ArrayList<>();
            show(root, all, new int[0]);
            int width = View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY);
            // Twice, as the text is only shrunk once a button knows its size
            for (int i = 0; i < 2; i++) {
                for (View v : all) v.forceLayout();
                root.measure(width, View.MeasureSpec.makeMeasureSpec(16000, View.MeasureSpec.EXACTLY));
                root.layout(0, 0, 720, 16000);
            }
            for (View v : all) {
                if (!(v instanceof android.widget.Button) || v instanceof CompoundButton) continue;
                TextView button = (TextView) v;
                android.text.Layout text = button.getLayout();
                if (text == null || text.getLineCount() == 0) continue;
                String what = language + " " + name(v.getContext(), v.getId()) + " \"" + button.getText() + "\" ";
                int room = v.getWidth() - v.getPaddingLeft() - v.getPaddingRight();
                // Less the space around the button's background
                if (text.getHeight() > v.getHeight() - 24) problems.add(what + "is too tall");
                for (int line = 0; line < text.getLineCount(); line++) {
                    if (text.getEllipsisCount(line) > 0 || text.getLineWidth(line) > room + 1) problems.add(what + "is cut off");
                    int end = text.getLineEnd(line);
                    if (end < text.getText().length() && Character.isLetterOrDigit(text.getText().charAt(end - 1))
                        && !language.matches("zh-CN|ja|ko")) problems.add(what + "is split inside a word");
                }
            }
            controller.pause().stop().destroy();
        }
        none(problems);
    }

    /** The main screen shows one page at a time: each is checked as it's seen. */
    private static final int[][] PAGES = {
        {R.id.page_settings, R.id.page_detail},
        {R.id.page_home, R.id.page_detail, R.id.block_stream, R.id.block_actions},
        {R.id.page_home, R.id.page_settings, R.id.block_stream, R.id.block_actions},
    };

    private static <T extends Activity> void checkScreen(Class<T> screen) {
        if (screen != MainActivity.class) checkScreen(screen, new int[0]);
        else for (int[] hidden : PAGES) checkScreen(screen, hidden);
    }

    private static <T extends Activity> void checkScreen(Class<T> screen, int[] hidden) {
        ActivityController<T> controller = Robolectric.buildActivity(screen).setup();
        try {
            ViewGroup root = controller.get().findViewById(android.R.id.content);
            List<View> all = new ArrayList<>();
            show(root, all, hidden);
            root.measure(View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(6000, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 411, 6000);

            Set<Integer> labelled = new HashSet<>();
            for (View v : all) if (v.getLabelFor() != View.NO_ID) labelled.add(v.getLabelFor());
            Set<String> problems = new java.util.TreeSet<>();
            for (View v : all) {
                if (!isControl(v)) continue;
                String id = v.getId() == View.NO_ID ? v.toString() : name(v.getContext(), v.getId());
                if (!labelled.contains(v.getId()) && !hasName(v)) problems.add(id + " has no name");
                if (v.getWidth() < 48 || v.getHeight() < 48) problems.add(id + " is only " + v.getWidth() + "x" + v.getHeight() + " dp");
            }
            AccessibilityHierarchyAndroid hierarchy = AccessibilityHierarchyAndroid.newBuilder(root).build();
            for (AccessibilityHierarchyCheck check : AccessibilityCheckPreset
                    .getAccessibilityHierarchyChecksForPreset(AccessibilityCheckPreset.LATEST)) {
                for (AccessibilityHierarchyCheckResult r : check.runCheckOnHierarchy(hierarchy)) {
                    if (r.getType() != AccessibilityCheckResultType.ERROR && r.getType() != AccessibilityCheckResultType.WARNING) continue;
                    String where = r.getElement() == null ? "" : r.getElement().getResourceName() + ": ";
                    problems.add(where + check.getClass().getSimpleName() + ", " + r.getMessage(Locale.ENGLISH));
                }
            }
            none(problems);
        } finally {
            controller.pause().stop().destroy();
        }
    }

    /** Also what only shows up with some settings, such as the PIN. */
    private static void show(View v, List<View> all, int[] hidden) {
        // The second column is for tablets
        if (v.getId() == R.id.column_end) return;
        for (int id : hidden) if (v.getId() == id) { v.setVisibility(View.GONE); return; }
        v.setVisibility(View.VISIBLE);
        all.add(v);
        if (v instanceof Spinner || !(v instanceof ViewGroup)) return;
        for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) show(((ViewGroup) v).getChildAt(i), all, hidden);
    }

    private static boolean isControl(View v) {
        return v.isClickable() || v instanceof CompoundButton || v instanceof Spinner || v instanceof SeekBar || v instanceof EditText;
    }

    private static boolean hasName(View v) {
        // What's typed in a field isn't its name
        if (v instanceof EditText) return ((EditText) v).getHint() != null;
        if (v.getContentDescription() != null) return true;
        if (v instanceof TextView) return ((TextView) v).getText().length() > 0 || v.getId() == R.id.tv_url;
        if (v instanceof Spinner || !(v instanceof ViewGroup)) return false;
        for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (hasName(((ViewGroup) v).getChildAt(i))) return true;
        return false;
    }

    private static void none(java.util.Collection<String> problems) {
        assertEquals("\n" + String.join("\n", problems) + "\n", 0, problems.size());
    }

    private static String name(Context ctx, int id) { return ctx.getResources().getResourceEntryName(id); }

    private static int color(Context ctx, int attr) {
        TypedValue value = new TypedValue();
        ctx.getTheme().resolveAttribute(attr, value, true);
        return value.resourceId != 0 ? ctx.getColor(value.resourceId) : value.data;
    }

    private static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
    }

    private static double luminance(int color) {
        return Color.luminance(color | 0xff000000);
    }
}
