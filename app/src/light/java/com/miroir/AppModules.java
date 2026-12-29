package com.miroir;

import com.miroir.aac.AacCodec;
import com.miroir.annexb.AnnexbFormat;
import com.miroir.browsers.BrowsersTarget;
import com.miroir.core.Module;
import com.miroir.core.Part;
import com.miroir.h264.H264Codec;
import com.miroir.jpeg.JpegCodec;
import com.miroir.links.LinksTarget;
import com.miroir.pcm.PcmCodec;
import com.miroir.screen.ScreenSource;
import com.miroir.mjpeg.MjpegFormat;
import com.miroir.mp4.Mp4Format;
import com.miroir.opus.OpusCodec;
import com.miroir.sound.PlaybackSound;
import com.miroir.wav.WavFormat;
import com.miroir.webm.WebmFormat;

import java.util.Arrays;
import java.util.List;

/** The modules Miroir Light is built with. */
final class AppModules {
    private AppModules() {}

    /** Light has no plugins: its own modules alone. */
    static List<Module> create(android.content.Context c) { return create(); }

    static List<Module> create() {
        return Arrays.asList(
            // The app around the stream
            new com.miroir.presets.Presets(),
            new com.miroir.diagnostics.Diagnostics(),
            new com.miroir.egg.Egg(),
            // Who may watch: Light has no HTTPS
            new com.miroir.access.AccessModule(false),
            // Measured in real browsers by scripts/live-mp4-test.mjs
            new BrowsersTarget(R.string.targets_browsers, Part.Use.list(
                new Part.Use("Chrome, Edge, Firefox", "", true),
                new Part.Use("Safari", "", true))),
            new LinksTarget(R.string.direct_links_label),
            new PcmCodec(),
            new ScreenSource(),
            new PlaybackSound(),
            new OpusCodec(),
            new AacCodec(),
            new Mp4Format(),
            new WavFormat(),
            new WebmFormat(),
            new AnnexbFormat(),
            new MjpegFormat(),
            new H264Codec(),
            new JpegCodec());
    }
}
