package com.miroir;

import com.miroir.aac.AacCodec;
import com.miroir.annexb.AnnexbFormat;
import com.miroir.core.Module;
import com.miroir.h264.H264Codec;
import com.miroir.jpeg.JpegCodec;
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

    static List<Module> create() {
        return Arrays.asList(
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
