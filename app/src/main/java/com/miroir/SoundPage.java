package com.miroir;

import android.app.Activity;
import android.graphics.Typeface;
import android.media.AudioFormat;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * The Sound page's two elements, the audio chain's ends: the source (with its live level and a test
 * tone) and the codec with its quality. It sets {@link SoundEnds} and never touches the chain.
 */
final class SoundPage {
    interface Host {
        /** Something changed: send it to a running stream and refresh the summaries. */
        void changed();
        /** The microphone is now the source: ask for it if it isn't allowed yet. */
        void askMic();
        boolean streaming();
        /** False with None as the source. */
        boolean audioOn();
        /** None, or back to a source; false when refused (the picture is None too). */
        boolean setAudio(boolean on);
        void highlight(Button b, boolean picked);
    }

    private final Activity a;
    private final SoundEnds ends;
    private final Host host;
    private final Button phone, mic, none, pcm, opus;
    private final Button[] qualities, rates, channels, encodings;
    private final ProgressBar level;
    private final TextView levelText;
    /** Custom picked, or a value picked by hand: the three rows show even when they match a preset. */
    private boolean custom;
    private boolean polling;

    SoundPage(Activity a, Settings settings, Host host) {
        this.a = a;
        this.ends = new SoundEnds(settings);
        this.host = host;
        phone = a.findViewById(R.id.btn_source_phone);
        mic = a.findViewById(R.id.btn_source_mic);
        none = a.findViewById(R.id.btn_source_sound_none);
        pcm = a.findViewById(R.id.btn_audio_pcm);
        opus = a.findViewById(R.id.btn_audio_opus);
        qualities = buttons(R.id.btn_quality_speech, R.id.btn_quality_music, R.id.btn_quality_studio, R.id.btn_quality_custom);
        rates = buttons(R.id.btn_rate_16k, R.id.btn_rate_22k, R.id.btn_rate_44k, R.id.btn_rate_48k);
        channels = buttons(R.id.btn_channels_mono, R.id.btn_channels_stereo);
        encodings = buttons(R.id.btn_encoding_8bit, R.id.btn_encoding_16bit, R.id.btn_encoding_float);
        level = a.findViewById(R.id.bar_sound_level);
        levelText = a.findViewById(R.id.tv_sound_level);
        phone.setText(tile(R.string.source_phone_sound, R.string.sound_source_phone_line));
        mic.setText(tile(R.string.sound_source_mic, R.string.sound_source_mic_line));
        none.setText(tile(R.string.source_none, R.string.sound_source_none_line));
        // The phone's sound needs Android 10, the microphone a build with it
        phone.setVisibility(MiroirService.canRecordApps() ? View.VISIBLE : View.GONE);
        mic.setVisibility(MiroirService.hasMic() ? View.VISIBLE : View.GONE);
        phone.setOnClickListener(v -> setSource(SoundEnds.PHONE));
        mic.setOnClickListener(v -> setSource(SoundEnds.MIC));
        none.setOnClickListener(v -> host.setAudio(false));
        pcm.setOnClickListener(v -> setCodec(MiroirService.CODEC_PCM));
        opus.setOnClickListener(v -> setCodec(MiroirService.CODEC_OPUS));
        for (int i = 0; i < qualities.length; i++) {
            String q = SoundEnds.QUALITIES[i];
            qualities[i].setOnClickListener(v -> setQuality(q));
        }
        for (int i = 0; i < rates.length; i++) {
            int r = SoundEnds.RATES[i];
            rates[i].setOnClickListener(v -> { custom = true; setRate(r); });
        }
        for (int i = 0; i < channels.length; i++) {
            int c = SoundEnds.CHANNELS[i];
            channels[i].setOnClickListener(v -> { custom = true; setChannels(c); });
        }
        for (int i = 0; i < encodings.length; i++) {
            int e = SoundEnds.ENCODINGS[i];
            encodings[i].setOnClickListener(v -> { custom = true; setEncoding(e); });
        }
        a.findViewById(R.id.btn_test_tone).setOnClickListener(v -> Tone.start(2));
    }

    SoundEnds ends() { return ends; }

    private Button[] buttons(int... ids) {
        Button[] b = new Button[ids.length];
        for (int i = 0; i < ids.length; i++) b[i] = a.findViewById(ids[i]);
        return b;
    }

    private CharSequence tile(int title, int line) {
        SpannableStringBuilder b = new SpannableStringBuilder(a.getString(title));
        b.setSpan(new StyleSpan(Typeface.BOLD), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int from = b.length() + 1;
        b.append('\n').append(a.getString(line));
        // The line under the name, a little smaller
        b.setSpan(new android.text.style.RelativeSizeSpan(0.85f), from, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    /** A real source: back from None too. */
    void setSource(String source) {
        boolean same = source.equals(ends.source());
        ends.source(source);
        if (!host.audioOn()) host.setAudio(true);
        else if (same) return;
        if (SoundEnds.MIC.equals(source)) host.askMic();
        refresh();
        host.changed();
    }

    void setCodec(String codec) {
        if (codec.equals(ends.codec())) return;
        ends.codec(codec);
        refresh();
        host.changed();
    }

    private void setQuality(String q) {
        custom = SoundEnds.CUSTOM.equals(q);
        ends.quality(q);
        refresh();
        host.changed();
    }

    /** False for a rate not offered. */
    boolean setRate(int rate) {
        if (indexOf(SoundEnds.RATES, rate) < 0) return false;
        ends.rate(rate);
        refresh();
        host.changed();
        return true;
    }

    boolean setChannels(int n) {
        if (indexOf(SoundEnds.CHANNELS, n) < 0) return false;
        ends.channels(n);
        refresh();
        host.changed();
        return true;
    }

    boolean setEncoding(int encoding) {
        if (indexOf(SoundEnds.ENCODINGS, encoding) < 0) return false;
        ends.encoding(encoding);
        refresh();
        host.changed();
        return true;
    }

    private static int indexOf(int[] values, int v) {
        for (int i = 0; i < values.length; i++) if (values[i] == v) return i;
        return -1;
    }

    /** The quality row as shown: the stored values' preset, or Custom once picked by hand. */
    String qualityShown() { return custom ? SoundEnds.CUSTOM : ends.quality(); }

    void refresh() {
        boolean on = host.audioOn(), any = MiroirService.canRecordSound();
        // Before Android 10 without a microphone there's no source to pick
        a.findViewById(R.id.block_sound_source).setVisibility(any ? View.VISIBLE : View.GONE);
        a.findViewById(R.id.tv_audio_hint).setVisibility(any ? View.GONE : View.VISIBLE);
        String now = MiroirService.soundSourceFor(ends.source());
        host.highlight(phone, on && SoundEnds.PHONE.equals(now));
        host.highlight(mic, on && SoundEnds.MIC.equals(now));
        host.highlight(none, !on);
        // Apps may keep their sound from being recorded; the microphone hears it anyway
        a.findViewById(R.id.tv_sound_source_hint).setVisibility(on && SoundEnds.PHONE.equals(now) ? View.VISIBLE : View.GONE);
        a.findViewById(R.id.block_sound_level).setVisibility(on && any ? View.VISIBLE : View.GONE);
        // Kept for when a source is picked again
        a.findViewById(R.id.card_sound_codec).setAlpha(on ? 1f : 0.38f);

        boolean isOpus = MiroirService.CODEC_OPUS.equals(ends.codec());
        host.highlight(pcm, !isOpus);
        host.highlight(opus, isOpus);
        String q = qualityShown();
        for (int i = 0; i < qualities.length; i++) host.highlight(qualities[i], SoundEnds.QUALITIES[i].equals(q));
        ((TextView) a.findViewById(R.id.tv_sound_quality)).setText(formatLine());
        a.findViewById(R.id.block_sound_custom).setVisibility(SoundEnds.CUSTOM.equals(q) ? View.VISIBLE : View.GONE);
        // Opus sets its own rate, and 16-bit
        pick(rates, SoundEnds.RATES, ends.rate(), !isOpus);
        pick(channels, SoundEnds.CHANNELS, ends.channels(), true);
        pick(encodings, SoundEnds.ENCODINGS, ends.encoding(), !isOpus);
        a.findViewById(R.id.tv_sample_rate_label).setAlpha(isOpus ? 0.38f : 1f);
        a.findViewById(R.id.tv_encoding_label).setAlpha(isOpus ? 0.38f : 1f);
    }

    private void pick(Button[] buttons, int[] values, int now, boolean enabled) {
        for (int i = 0; i < buttons.length; i++) {
            host.highlight(buttons[i], values[i] == now);
            buttons[i].setEnabled(enabled);
            // highlight() sets the colors, which hides the disabled look
            buttons[i].setAlpha(enabled ? 1f : 0.38f);
        }
    }

    /** What is sent: with Opus 48 kHz and 16-bit whatever is stored; with PCM, as stored. */
    String formatLine() {
        boolean isOpus = MiroirService.CODEC_OPUS.equals(ends.codec());
        int rate = isOpus ? 48000 : ends.rate();
        String khz = java.math.BigDecimal.valueOf(rate / 1000.0).stripTrailingZeros().toPlainString();
        String line = a.getString(R.string.summary_pair, a.getString(R.string.rate_khz, khz),
            a.getString(ends.channels() == 1 ? R.string.channels_mono : R.string.channels_stereo));
        if (isOpus) return line;
        int e = ends.encoding();
        return a.getString(R.string.summary_pair, line, a.getString(e == AudioFormat.ENCODING_PCM_8BIT ? R.string.encoding_8bit
            : e == AudioFormat.ENCODING_PCM_FLOAT ? R.string.encoding_float : R.string.encoding_16bit));
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!polling) return;
            boolean live = host.streaming() && level.isShown();
            SoundLevel.wanted = live;
            level.setProgress(live ? SoundLevel.meter(SoundLevel.take()) : 0);
            CharSequence text = a.getText(live ? R.string.sound_level_now : R.string.sound_level_idle);
            if (!text.toString().contentEquals(levelText.getText())) levelText.setText(text);
            level.postDelayed(this, live ? 150 : 1000);
        }
    };

    /** The meter reads the level while the app is in front; the recording measures nothing otherwise. */
    void meter(boolean on) {
        polling = on;
        level.removeCallbacks(poll);
        if (on) level.post(poll);
        else SoundLevel.wanted = false;
    }
}
