package com.miroir;

import android.content.Context;

import com.miroir.core.Module;
import com.miroir.core.Muxer;
import com.miroir.core.Push;
import com.miroir.pluginhost.Plugins;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SrtPluginTest {
    private final Context c = RuntimeEnvironment.getApplication();

    @After
    public void tearDown() { Plugins.forget(); }

    @Test
    public void installedFromTheRepositoryItIsAPushBesideRtmpAndWhip() throws Exception {
        List<Module> all = PluginTestRepo.install(c, "com.miroir.plugin.srt");
        Module srt = PluginTestRepo.find(all, "srt");
        assertTrue(srt instanceof Push);
        assertEquals("Live to a server (SRT)", c.getString(((Push) srt).title()));
        assertEquals(Push.State.OFF, ((Push) srt).state());
        // The container it sends, so its needs are met as RTMP's are by FLV
        Module ts = PluginTestRepo.find(all, "mpegts");
        assertTrue(ts instanceof Muxer);
        assertTrue(((Push) srt).needs().contains("mpegts"));
        assertTrue(PluginTestRepo.find(all, "rtmp") instanceof Push);
    }

    @Test
    public void theStreamGetsEachPushOnWithItsAddressAndKey() {
        Map<String, String[]> on = MiroirService.readPushes(
            "{\"srt\":{\"on\":true,\"url\":\" srt://h:9000 \",\"key\":\"publish:x\"},\"off\":{\"on\":false,\"url\":\"srt://h:1\"},"
                + "\"empty\":{\"on\":true,\"url\":\"\"},\"rtmp\":{\"on\":true,\"url\":\"rtmp://h/a\"}}");
        assertEquals(1, on.size());
        assertEquals("srt://h:9000", on.get("srt")[0]);
        assertEquals("publish:x", on.get("srt")[1]);
        assertFalse(MiroirService.readPushes("not json").containsKey("srt"));
    }
}
