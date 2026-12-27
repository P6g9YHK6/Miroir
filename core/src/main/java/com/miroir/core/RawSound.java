package com.miroir.core;

/** A format of the sound as recorded, with no codec: gets every read of the recording. */
public interface RawSound extends Format {
    /** {@code pcm} as recorded (see {@link Hub.Recording}), a copy to keep. */
    void samples(byte[] pcm);
}
