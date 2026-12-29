package com.miroir;

import com.miroir.core.Setting;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DeclaredSettingsTest {
    private static Setting find(List<Setting> all, String name) {
        for (Setting s : all) if (s.named(name)) return s;
        return null;
    }

    @Test
    public void theTargetsKeepTheirNamesAndAPushIsAlsoPushAndItsId() {
        List<Setting> all = MainActivity.declared(AppModules.create());
        for (String k : new String[]{"browsers", "direct_links", "rtsp", "onvif", "rtmp", "rtmp_url", "rtmp_key", "whip", "whip_url", "whip_token"})
            assertNotNull(k, find(all, k));
        assertEquals("rtmp_url", find(all, "push_rtmp_url").key);
        assertEquals("whip_token", find(all, "push_whip_key").key);
        // What sends the stream out or is a secret waits for the app's switch
        assertTrue(find(all, "rtmp").guarded);
        assertTrue(find(all, "rtmp_key").guarded);
        assertTrue(find(all, "whip_url").guarded);
        assertFalse(find(all, "rtsp").guarded);
        assertFalse(find(all, "whip").guarded);
    }
}
