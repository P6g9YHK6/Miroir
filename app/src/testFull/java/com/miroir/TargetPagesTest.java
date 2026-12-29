package com.miroir;

import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;

/**
 * The target pages drawn from their modules' declarations carry the rows the hand-made ones had:
 * every text, field and switch, in order, with its id, words, hint, input type and spacing
 * (target_pages.txt, recorded from the hand-made layout).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TargetPagesTest {
    static final int[] PAGES = {R.id.card_browsers, R.id.card_direct, R.id.card_rtsp, R.id.card_onvif, R.id.card_rtmp, R.id.card_whip};

    static String rows(MainActivity a) {
        StringBuilder b = new StringBuilder();
        for (int id : PAGES) {
            View page = a.findViewById(id);
            b.append("== ").append(a.getResources().getResourceEntryName(id)).append('\n');
            dump(page, b);
        }
        return b.toString();
    }

    private static void dump(View v, StringBuilder b) {
        if (v instanceof ViewGroup && !(v instanceof TextView)) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) dump(g.getChildAt(i), b);
            return;
        }
        if (!(v instanceof TextView)) return;
        TextView t = (TextView) v;
        String kind = v instanceof CompoundButton ? "switch" : v instanceof EditText ? "field" : "text";
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        int top = lp instanceof ViewGroup.MarginLayoutParams ? ((ViewGroup.MarginLayoutParams) lp).topMargin : 0;
        b.append(kind)
            .append(" id=").append(name(v, v.getId()))
            .append(" text=").append(kind.equals("text") ? t.getText() : "")
            .append(" hint=").append(t.getHint() == null ? "" : t.getHint())
            .append(" input=").append(kind.equals("field") ? t.getInputType() : 0)
            .append(" size=").append(Math.round(t.getTextSize()))
            .append(" top=").append(top)
            .append(" width=").append(lp == null ? "?" : lp.width)
            .append(" mono=").append(t.getTypeface() != null && t.getTypeface().equals(android.graphics.Typeface.MONOSPACE))
            .append(" select=").append(t.isTextSelectable())
            .append(" live=").append(v.getAccessibilityLiveRegion())
            .append(" label=").append(name(v, t.getLabelFor()))
            .append('\n');
    }

    /** An id by its name; one made at run time, as a drawn row without a name of its own has, "made" */
    private static String name(View v, int id) {
        if (id == View.NO_ID) return "-";
        try {
            return v.getResources().getResourceEntryName(id);
        } catch (android.content.res.Resources.NotFoundException e) {
            return "made";
        }
    }

    @Test
    public void theDrawnPagesHaveTheRowsTheHandMadeOnesHad() throws Exception {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = c.create().get();
        String now = rows(a);
        c.destroy();
        File want = new File("src/testFull/resources/target_pages.txt");
        if (!want.exists()) want = new File("app/src/testFull/resources/target_pages.txt");
        if (System.getProperty("record") != null || !want.exists()) Files.write(new File(System.getProperty("java.io.tmpdir"), "target_pages.txt").toPath(), now.getBytes(StandardCharsets.UTF_8));
        assertEquals(new String(Files.readAllBytes(want.toPath()), StandardCharsets.UTF_8), now);
    }

    @Test
    public void aPluginsPushIsDrawnTheWayRtmpIs() throws Exception {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = c.create().get();
        try {
            com.miroir.core.Module srt = PluginTestRepo.find(PluginTestRepo.install(a, "com.miroir.plugin.srt"), "srt");
            android.widget.LinearLayout body = new android.widget.LinearLayout(a);
            body.setOrientation(android.widget.LinearLayout.VERTICAL);
            java.util.Map<String, View> v = TargetPage.draw(a, body, srt, srt.settings());
            StringBuilder b = new StringBuilder();
            dump(body, b);
            String rows = b.toString().replaceAll(" id=\\S+", "").replaceAll(" label=\\S+", "");
            assertEquals("text text=Live to a server (SRT) hint= input=0 size=15 top=0 width=-2 mono=false select=false live=0\n"
                + "text text=OBS, vMix, SRT servers. Puts the stream in H.264 or H.265, sound in AAC hint= input=0 size=13 top=2 width=-2 mono=false select=false live=0\n"
                + "switch text= hint= input=0 size=14 top=0 width=-2 mono=false select=false live=0\n"
                + "text text=Server address hint= input=0 size=15 top=10 width=-2 mono=false select=false live=0\n"
                + "field text= hint=srt://192.168.1.20:9000 input=17 size=14 top=0 width=-1 mono=true select=false live=0\n"
                + "text text=Stream id, if it asks for one hint= input=0 size=15 top=6 width=-2 mono=false select=false live=0\n"
                + "field text= hint= input=129 size=14 top=0 width=-1 mono=true select=false live=0\n"
                + "text text= hint= input=0 size=13 top=6 width=-1 mono=false select=false live=1\n", rows);
            // The address is checked as it's typed
            android.widget.EditText url = (android.widget.EditText) v.get("push_srt_url");
            url.setText("rtmp://x");
            assertEquals("Starts with srt://", String.valueOf(url.getError()));
            url.setText("srt://h:9000");
            assertEquals(null, url.getError());
        } finally {
            com.miroir.pluginhost.Plugins.forget();
            c.destroy();
        }
    }
}
