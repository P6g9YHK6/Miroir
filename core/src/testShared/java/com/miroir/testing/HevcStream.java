package com.miroir.testing;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** The libx265 test stream, as an encoder gives it: parameter sets, then one picture per frame. */
public final class HevcStream {
    public final byte[] vps, sps, pps;
    /** Each picture in Annex B, without its parameter sets */
    public final List<byte[]> frames = new ArrayList<>();
    public final List<Boolean> keys = new ArrayList<>();

    private HevcStream(byte[] vps, byte[] sps, byte[] pps) {
        this.vps = vps;
        this.sps = sps;
        this.pps = pps;
    }

    public static HevcStream load() throws IOException {
        byte[] all;
        try (InputStream in = HevcStream.class.getResourceAsStream("/hevc/testsrc.h265")) {
            if (in == null) throw new IOException("no /hevc/testsrc.h265");
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
            all = o.toByteArray();
        }
        List<int[]> nals = new ArrayList<>();
        int start = -1;
        for (int i = 0; i + 2 < all.length; i++) {
            if (all[i] == 0 && all[i + 1] == 0 && all[i + 2] == 1) {
                if (start >= 0) nals.add(new int[]{start, trim(all, start, i)});
                start = i + 3;
                i += 2;
            }
        }
        nals.add(new int[]{start, all.length});
        byte[] vps = null, sps = null, pps = null;
        ByteArrayOutputStream frame = null;
        boolean key = false;
        HevcStream s = null;
        for (int[] n : nals) {
            byte[] u = java.util.Arrays.copyOfRange(all, n[0], n[1]);
            int type = (u[0] >> 1) & 0x3f;
            if (type == 32 && vps == null) vps = u;
            else if (type == 33 && sps == null) sps = u;
            else if (type == 34 && pps == null) pps = u;
            if (type >= 32) continue;
            if (s == null) s = new HevcStream(vps, sps, pps);
            // A slice that starts a picture: first_slice_segment_in_pic_flag
            boolean first = (u[2] & 0x80) != 0;
            if (first && frame != null) {
                s.frames.add(frame.toByteArray());
                s.keys.add(key);
            }
            if (first) {
                frame = new ByteArrayOutputStream();
                key = type >= 16 && type <= 23;
            }
            frame.write(new byte[]{0, 0, 0, 1}, 0, 4);
            frame.write(u, 0, u.length);
        }
        s.frames.add(frame.toByteArray());
        s.keys.add(key);
        return s;
    }

    private static int trim(byte[] b, int from, int to) {
        while (to > from && b[to - 1] == 0) to--;
        return to;
    }

    /** Whether ffprobe and ffmpeg are on this machine. */
    public static boolean ffmpeg() {
        try {
            return new ProcessBuilder("ffprobe", "-version").redirectErrorStream(true).start().waitFor(20, TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    /** The codec ffprobe finds in {@code file}'s first video stream. */
    public static String probeCodec(File file) throws Exception {
        return run("ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=codec_name",
            "-of", "default=nw=1:nk=1", file.getPath()).trim();
    }

    /** How many frames ffmpeg decodes from {@code input} (a file or a URL), with errors failing it. */
    public static int decodedFrames(String... input) throws Exception {
        List<String> cmd = new ArrayList<>(java.util.Arrays.asList("ffmpeg", "-v", "error", "-xerror"));
        cmd.addAll(java.util.Arrays.asList(input));
        cmd.addAll(java.util.Arrays.asList("-map", "0:v:0", "-f", "framemd5", "-"));
        String out = run(cmd.toArray(new String[0]));
        int n = 0;
        for (String line : out.split("\n")) if (!line.startsWith("#") && line.contains(",")) n++;
        return n;
    }

    public static String run(String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
        }
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("timed out: " + String.join(" ", cmd));
        }
        String s = o.toString("UTF-8");
        if (p.exitValue() != 0) throw new IllegalStateException(String.join(" ", cmd) + " failed:\n" + s);
        return s;
    }
}
