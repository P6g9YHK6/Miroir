package com.miroir;

import com.miroir.camera.CameraControls;
import com.miroir.camera.CameraModule;
import com.miroir.control.RemoteControlModule;
import com.miroir.cast.CastTarget;
import com.miroir.aac.AacCodec;
import com.miroir.annexb.AnnexbFormat;
import com.miroir.browsers.BrowsersTarget;
import com.miroir.core.Module;
import com.miroir.core.Part;
import com.miroir.dlna.DlnaTarget;
import com.miroir.eq.EqMod;
import com.miroir.volume.VolumeMod;
import com.miroir.mic.MicSound;
import com.miroir.h264.H264Codec;
import com.miroir.jpeg.JpegCodec;
import com.miroir.links.LinksTarget;
import com.miroir.bubble.BubbleLayout;
import com.miroir.pcm.PcmCodec;
import com.miroir.screen.ScreenSource;
import com.miroir.rtp.RtpFormat;
import com.miroir.mjpeg.MjpegFormat;
import com.miroir.mp4.Mp4Format;
import com.miroir.onvif.OnvifTarget;
import com.miroir.crop.CropMod;
import com.miroir.flip.FlipLook;
import com.miroir.turn.TurnMod;
import com.miroir.gray.GrayLook;
import com.miroir.opus.OpusCodec;
import com.miroir.rtmp.FlvMuxer;
import com.miroir.rtmp.RtmpTarget;
import com.miroir.rtsp.RtspTarget;
import com.miroir.sound.PlaybackSound;
import com.miroir.wav.WavFormat;
import com.miroir.webm.WebmFormat;
import com.miroir.stamp.StampMod;
import com.miroir.text.TextMod;

import java.util.Arrays;
import java.util.List;

/** The modules Miroir is built with. Adding or leaving one out is one line here. */
final class AppModules {
    private AppModules() {}

    /** The built-in modules, then those of the plugins installed and allowed, loaded once per process. */
    static List<Module> create(android.content.Context c) {
        List<Module> all = new java.util.ArrayList<>(create());
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (Module m : all) ids.add(m.id());
        all.addAll(com.miroir.pluginhost.Plugins.load(c, ids));
        return all;
    }

    /** The built-in modules alone: what the map of the build draws. */
    static List<Module> create() {
        return Arrays.asList(
            // The app around the stream
            new com.miroir.mdns.MdnsModule(),
            new com.miroir.presets.Presets(),
            new com.miroir.diagnostics.Diagnostics(),
            new com.miroir.egg.Egg(),
            // Who may watch, HTTPS too
            new com.miroir.access.AccessModule(true),
            // Measured in real browsers by scripts/live-mp4-test.mjs
            new BrowsersTarget(R.string.targets_browsers, Part.Use.list(
                new Part.Use("Chrome, Edge, Firefox", "Opus or AAC in MP4", true),
                new Part.Use("Safari", "AAC only in MP4", true))),
            // A TV that speaks both plays over Cast, the first
            new CastTarget(),
            new DlnaTarget(),
            new RtspTarget(R.string.rtsp_label),
            new OnvifTarget(R.string.onvif_label),
            new RtmpTarget(R.string.rtmp_label),
            new com.miroir.whip.WhipTarget(R.string.whip_label),
            new CameraModule(),
            // Control: the screen's above the camera's, like Screen and Camera
            new RemoteControlModule(AccessibilityInput.class, MiroirService::isStreamActive),
            new CameraControls(),
            new StampMod(),
            new TextMod(),
            new GrayLook(),
            new FlipLook(),
            new CropMod(),
            new TurnMod(),
            new OpusCodec(),
            new AacCodec(),
            new LinksTarget(R.string.direct_links_label),
            new PcmCodec(),
            new ScreenSource(),
            new RtpFormat(),
            new BubbleLayout(),
            new PlaybackSound(),
            new MicSound(),
            new VolumeMod(),
            new EqMod(),
            new com.miroir.leveler.LevelerMod(),
            new com.miroir.gate.GateMod(),
            new com.miroir.delay.DelayMod(),
            new com.miroir.balance.BalanceMod(),
            new com.miroir.mono.MonoMod(),
            new Mp4Format(),
            new WavFormat(),
            new WebmFormat(),
            new com.miroir.hls.HlsFormat(),
            new FlvMuxer(),
            new AnnexbFormat(),
            new MjpegFormat(),
            new H264Codec(),
            new JpegCodec());
    }
}
