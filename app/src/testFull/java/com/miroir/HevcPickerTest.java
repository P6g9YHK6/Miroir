package com.miroir;

import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.view.View;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.MediaCodecInfoBuilder;
import org.robolectric.shadows.ShadowMediaCodecList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** H.265 shows in the picker with its plugin on a phone whose encoder has video/hevc (without one: HevcCodecTest). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class HevcPickerTest {
    @After
    public void tearDown() {
        com.miroir.pluginhost.Plugins.forget();
        ShadowMediaCodecList.reset();
    }

    private static int shown() throws Exception {
        {
            ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName("c2.test.hevc.encoder").setIsEncoder(true)
                .setCapabilities(MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
                    .setMediaFormat(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, 1920, 1080))
                    .setIsEncoder(true)
                    .setColorFormats(new int[]{MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface}).build()).build());
        }
        PluginTestRepo.install(RuntimeEnvironment.getApplication(), "com.miroir.plugin.hevc");
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            return c.get().findViewById(R.id.btn_codec_h265).getVisibility();
        } finally {
            c.destroy();
        }
    }

    @Test
    public void showsWhereThePhoneEncodesIt() throws Exception {
        assertEquals(View.VISIBLE, shown());
        assertTrue(MiroirService.codec(MiroirService.CODEC_H265) != null);
    }
}
