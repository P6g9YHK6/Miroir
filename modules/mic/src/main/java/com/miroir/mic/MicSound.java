package com.miroir.mic;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;

import com.miroir.core.AudioMod;
import com.miroir.core.AudioStep;
import com.miroir.core.SoundMix;
import com.miroir.core.SoundSource;

/**
 * The phone's microphone: the room, on any Android, with or without the screen capture. A step
 * of the audio composer, added in where it sits: after a volume at 0, it's the microphone alone.
 */
public final class MicSound implements SoundSource, AudioMod {
    @Override public boolean microphone() { return true; }
    @Override public String id() { return "mic"; }
    @Override public String label() { return "Microphone"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "mic_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "mic_hint"); }
    @Override public AudioStep step() { return new Mic(); }

    // The caller holds RECORD_AUDIO
    @SuppressLint("MissingPermission")
    @Override
    public AudioRecord open(MediaProjection projection, AudioFormat format, int bufferBytes) {
        // CAMCORDER: tuned for filming a room, where MIC on some phones is tuned for calls
        return new AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferBytes)
            .build();
    }

    /** One microphone step: its level in percent, "100" as recorded. */
    static final class Mic implements AudioStep {
        volatile int percent = 100;
        private byte[] got = new byte[0];
        private int gotBytes;

        @Override public String value() { return String.valueOf(percent); }

        @Override
        public void set(String value) {
            try {
                percent = Math.max(0, Math.min(200, Math.round(Integer.parseInt(value.trim()) / 5f) * 5));
            } catch (RuntimeException e) {
                percent = 100;
            }
        }

        @Override public String summary(Context c) { return levelText(percent); }

        @Override public int[] levels() { return new int[]{percent}; }

        @Override
        public void levels(int[] l) {
            if (l != null && l.length > 0) set(String.valueOf(l[0]));
        }

        @Override public String[] levelNames(Context c) { return new String[]{com.miroir.core.Words.get(c, "mic_name")}; }
        @Override public int levelMin() { return 0; }
        @Override public int levelMax() { return 200; }
        @Override public int levelStep() { return 5; }
        @Override public String levelText(int v) { return v + " %"; }
        @Override public String levelEnd(int v) { return v + " %"; }

        @Override public boolean takesMic() { return true; }

        @Override
        public void mic(byte[] pcm, int bytes) {
            if (got.length < bytes) got = new byte[bytes];
            System.arraycopy(pcm, 0, got, 0, bytes);
            gotBytes = bytes;
        }

        @Override
        public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) {
            int n = Math.min(bytes, gotBytes);
            if (n > 0 && percent > 0) SoundMix.add(pcm, got, n, encoding, percent / 100f);
            gotBytes = 0;
        }
    }
}
