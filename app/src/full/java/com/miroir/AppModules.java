package com.miroir;

import com.miroir.camera.CameraModule;
import com.miroir.cast.CastTarget;
import com.miroir.aac.AacCodec;
import com.miroir.annexb.AnnexbFormat;
import com.miroir.core.Module;
import com.miroir.dlna.DlnaTarget;
import com.miroir.eq.Equalizer;
import com.miroir.mic.MicSound;
import com.miroir.h264.H264Codec;
import com.miroir.jpeg.JpegCodec;
import com.miroir.mjpeg.MjpegFormat;
import com.miroir.mp4.Mp4Format;
import com.miroir.onvif.OnvifTarget;
import com.miroir.flip.FlipLook;
import com.miroir.gray.GrayLook;
import com.miroir.opus.OpusCodec;
import com.miroir.rtsp.RtspTarget;
import com.miroir.sound.PlaybackSound;
import com.miroir.wav.WavFormat;
import com.miroir.webm.WebmFormat;
import com.miroir.stamp.StampMod;

import java.util.Arrays;
import java.util.List;

/** The modules Miroir is built with. Adding or leaving one out is one line here. */
final class AppModules {
    private AppModules() {}

    static List<Module> create() {
        return Arrays.asList(
            new CastTarget(),
            new DlnaTarget(),
            new RtspTarget(R.string.rtsp_label),
            new OnvifTarget(R.string.onvif_label),
            new CameraModule(),
            new StampMod(),
            new GrayLook(),
            new FlipLook(),
            new OpusCodec(),
            new AacCodec(),
            new PlaybackSound(),
            new MicSound(),
            new Equalizer(),
            new Mp4Format(),
            new WavFormat(),
            new WebmFormat(),
            new AnnexbFormat(),
            new MjpegFormat(),
            new H264Codec(),
            new JpegCodec());
    }
}
