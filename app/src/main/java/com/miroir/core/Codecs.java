package com.miroir.core;

import java.util.Arrays;
import java.util.List;

/** The codecs Miroir knows, by kind: what a picture or a sound can be encoded in. */
public final class Codecs {
    private Codecs() {}

    public static final List<String> VIDEO = Arrays.asList("h264", "jpeg");
    public static final List<String> AUDIO = Arrays.asList("opus", "aac", "pcm");
}
