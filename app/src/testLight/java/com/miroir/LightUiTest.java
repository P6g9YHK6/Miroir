package com.miroir;

import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.robolectric.RuntimeEnvironment;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Keeps Miroir Light as it was decided: what it shows is compared with a snapshot, so anything
 * new that becomes visible fails here, and what it serves and takes over ADB is checked too.
 *
 * After a change Light is meant to have: UPDATE_LIGHT_UI=1 ./gradlew testLightDebugUnitTest
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w411dp-h891dp")
public class LightUiTest {

    private static final File SNAPSHOT = new File("src/testLight/resources/light-ui.txt");
    /** Texts that change from one run to the next: only their id counts. */
    private static final Set<String> CHANGING = new HashSet<>(Arrays.asList(
        "tv_url", "tv_url_hint", "tv_url_scheme", "tv_pin_big", "tv_status", "tv_viewers", "tv_version", "tv_version_home", "tv_version_footer"));

    private final Context context = RuntimeEnvironment.getApplication();

    @Test
    public void isTheLightEdition() {
        assertTrue(BuildConfig.LIGHT);
        assertTrue(Light.ON);
        assertTrue(context.getString(R.string.app_name).startsWith("Miroir Light"));
    }

    @Test
    public void showsWhatTheSnapshotSays() throws Exception {
        Set<String> seen = new TreeSet<>();
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        look(a, "home", seen);
        a.findViewById(R.id.btn_settings).performClick();
        look(a, "settings", seen);
        int[] headers = {R.id.header_picture, R.id.header_sound, R.id.header_targets, R.id.header_network,
            R.id.header_mods, R.id.header_diagnostics};
        for (int h : headers) {
            View header = a.findViewById(h);
            if (!header.isShown()) continue;
            header.performClick();
            look(a, a.getResources().getResourceEntryName(h).replace("header_", ""), seen);
            a.getOnBackPressedDispatcher().onBackPressed();
        }
        // A tablet shows every section at once: the hidden ones must stay hidden there too
        Configuration c = new Configuration(a.getResources().getConfiguration());
        c.screenWidthDp = 1280;
        c.screenHeightDp = 800;
        a.onConfigurationChanged(c);
        look(a, "tablet", seen);
        controller.destroy();

        String now = String.join("\n", seen) + "\n";
        if (System.getenv("UPDATE_LIGHT_UI") != null) {
            Files.write(SNAPSHOT.toPath(), now.getBytes(StandardCharsets.UTF_8));
            return;
        }
        String was = SNAPSHOT.exists() ? new String(Files.readAllBytes(SNAPSHOT.toPath()), StandardCharsets.UTF_8) : "";
        if (!was.equals(now)) {
            Set<String> added = new TreeSet<>(seen), gone = new TreeSet<>(Arrays.asList(was.split("\n")));
            added.removeAll(Arrays.asList(was.split("\n")));
            gone.removeAll(seen);
            gone.remove("");
            fail("Miroir Light shows something else than its snapshot (" + SNAPSHOT + ").\n"
                + "New: " + added + "\nGone: " + gone + "\n"
                + "If Light should show it, add it to app/src/light/assets/light-allowlist.txt and run "
                + "UPDATE_LIGHT_UI=1 ./gradlew testLightDebugUnitTest");
        }
    }

    /** Every visible view of Miroir's layouts, by id, and every visible text. */
    private static void look(MainActivity a, String where, Set<String> seen) {
        View root = a.getWindow().getDecorView();
        // What would be drawn next: Light hides anything shown since, right before that
        root.getViewTreeObserver().dispatchOnPreDraw();
        Set<String> ours = new HashSet<>();
        for (int layout : Light.LAYOUTS) ours.addAll(Light.idsIn(a.getResources(), layout));
        collect(root, a, ours, where, seen);
    }

    private static void collect(View v, MainActivity a, Set<String> ours, String where, Set<String> seen) {
        if (!v.isShown()) return;
        String id = null;
        if (v.getId() != View.NO_ID) {
            try { id = a.getResources().getResourceEntryName(v.getId()); } catch (android.content.res.Resources.NotFoundException ignored) {}
        }
        if (id != null && !ours.contains(id)) id = null;
        if (v instanceof TextView && !(v instanceof android.widget.EditText)) {
            CharSequence t = ((TextView) v).getText();
            if (t != null && t.length() > 0) {
                String text = id != null && CHANGING.contains(id) ? "..." : t.toString().replace('\n', ' ');
                // The debug build's own name, the release's in the snapshot
                if (text.equals("Miroir Light Debug")) text = "Miroir Light";
                seen.add(where + " " + (id != null ? id : "-") + " \"" + text + "\"");
                return;
            }
        }
        if (id != null) seen.add(where + " " + id);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), a, ours, where, seen);
        }
    }

    @Test
    public void servesOnlyItsRoutes() {
        for (String yes : new String[]{"/", "/stream", "/video.mp4", "/audio", "/events", "/ping", "/snapshot.jpg"})
            assertTrue(yes, Light.route(context, yes));
        for (String no : new String[]{"/control", "/onvif/device_service", "/anything-new"})
            assertFalse(no, Light.route(context, no));
    }

    @Test
    public void takesOnlyItsSettingsOverAdb() {
        for (String yes : new String[]{"fps", "quality", "percent", "auto_quality", "audio", "theme", "pin", "auth"})
            assertTrue(yes, Light.key(context, yes));
        for (String no : new String[]{"camera", "rtsp", "onvif", "motion", "timestamp", "nvr_control", "https",
            "control", "mdns", "something_new"})
            assertFalse(no, Light.key(context, no));
        // Every setting Light takes is one Miroir knows
        List<String> known = new ArrayList<>(Arrays.asList(MainActivity.SET_KEYS));
        known.addAll(Arrays.asList(MainActivity.PROTECTION_KEYS));
        for (com.miroir.core.Setting s : MainActivity.declared(AppModules.create())) known.add(s.key);
        for (String k : allowlist("key")) assertTrue("unknown key on the list: " + k, known.contains(k));
    }

    @Test
    public void offersThreeThemes() throws Exception {
        Method count = MainActivity.class.getDeclaredMethod("themeCount");
        count.setAccessible(true);
        assertEquals(3, count.invoke(null));
    }

    /** A layout Light doesn't know would show all its views: each one must be in Light.LAYOUTS. */
    @Test
    public void knowsEveryLayout() {
        Set<String> listed = new TreeSet<>();
        for (int l : Light.LAYOUTS) listed.add(context.getResources().getResourceEntryName(l));
        Set<String> files = new TreeSet<>();
        String[] names = new File("src/main/res/layout").list();
        assertTrue("layouts not found from " + new File(".").getAbsolutePath(), names != null && names.length > 0);
        for (String n : names) if (n.endsWith(".xml")) files.add(n.substring(0, n.length() - 4));
        assertEquals(files, listed);
    }

    /** No stale names on the list: each view on it still exists. */
    @Test
    public void listsOnlyViewsThatExist() {
        Set<String> ours = new HashSet<>();
        for (int layout : Light.LAYOUTS) ours.addAll(Light.idsIn(context.getResources(), layout));
        for (String v : allowlist("view")) assertTrue("no such view any more: " + v, ours.contains(v));
    }

    private List<String> allowlist(String kind) {
        List<String> out = new ArrayList<>();
        try {
            for (String line : new String(readAll(), StandardCharsets.UTF_8).split("\n")) {
                String[] p = line.trim().split("\\s+", 2);
                if (p.length == 2 && p[0].equals(kind)) out.add(p[1]);
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return out;
    }

    private byte[] readAll() throws IOException {
        try (java.io.InputStream in = context.getAssets().open(Light.LIST)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toByteArray();
        }
    }
}
