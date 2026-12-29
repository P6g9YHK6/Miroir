package com.miroir.whip;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The SDP of a WHIP session (RFC 9725 4.4): one bundled, send-only offer with H.264 and Opus,
 * the phone as DTLS client and ICE agent in control, and what the answer says back.
 */
final class Sdp {
    private Sdp() {}

    static final int VIDEO_PT = 96, AUDIO_PT = 111;

    /** What the offer says about the phone. */
    static final class Offer {
        String ufrag, pwd, fingerprint;
        /** Three bytes of the SPS as hex, such as "42e01f"; null without picture. */
        String profileLevel;
        boolean audio;
        int audioChannels = 2;
        long videoSsrc, audioSsrc;
        final List<InetSocketAddress> candidates = new ArrayList<>();
    }

    static String offer(Offer o) {
        StringBuilder s = new StringBuilder();
        boolean video = o.profileLevel != null;
        s.append("v=0\r\no=- ").append(System.currentTimeMillis()).append(" 2 IN IP4 127.0.0.1\r\ns=Miroir\r\nt=0 0\r\n");
        s.append("a=group:BUNDLE").append(video ? " 0" : "").append(o.audio ? " 1" : "").append("\r\n");
        if (video) {
            media(s, o, "video", 0, VIDEO_PT);
            s.append("a=rtpmap:").append(VIDEO_PT).append(" H264/90000\r\n");
            s.append("a=rtcp-fb:").append(VIDEO_PT).append(" nack\r\n");
            s.append("a=rtcp-fb:").append(VIDEO_PT).append(" nack pli\r\n");
            s.append("a=rtcp-fb:").append(VIDEO_PT).append(" ccm fir\r\n");
            s.append("a=fmtp:").append(VIDEO_PT).append(" level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=")
                .append(o.profileLevel).append("\r\n");
            s.append("a=ssrc:").append(o.videoSsrc).append(" cname:miroir\r\n");
            candidates(s, o);
        }
        if (o.audio) {
            media(s, o, "audio", 1, AUDIO_PT);
            s.append("a=rtpmap:").append(AUDIO_PT).append(" opus/48000/2\r\n");
            s.append("a=fmtp:").append(AUDIO_PT).append(" minptime=10;useinbandfec=1")
                .append(o.audioChannels > 1 ? ";stereo=1;sprop-stereo=1" : "").append("\r\n");
            s.append("a=ssrc:").append(o.audioSsrc).append(" cname:miroir\r\n");
            if (!video) candidates(s, o);
        }
        return s.toString();
    }

    private static void media(StringBuilder s, Offer o, String kind, int mid, int pt) {
        s.append("m=").append(kind).append(" 9 UDP/TLS/RTP/SAVPF ").append(pt).append("\r\n");
        s.append("c=IN IP4 0.0.0.0\r\n");
        s.append("a=ice-ufrag:").append(o.ufrag).append("\r\na=ice-pwd:").append(o.pwd).append("\r\n");
        s.append("a=fingerprint:sha-256 ").append(o.fingerprint).append("\r\n");
        // Only the DTLS client role (RFC 9725 4.4.4)
        s.append("a=setup:active\r\n");
        s.append("a=mid:").append(mid).append("\r\na=sendonly\r\n");
        s.append("a=msid:miroir ").append(kind).append("\r\n");
        s.append("a=rtcp-mux\r\na=rtcp-mux-only\r\na=rtcp-rsize\r\n");
    }

    /** Bundled: the candidates go in the first section only, its transport is everyone's. */
    private static void candidates(StringBuilder s, Offer o) {
        int foundation = 1;
        for (InetSocketAddress a : o.candidates) {
            String ip = a.getAddress().getHostAddress();
            int pct = ip.indexOf('%');
            if (pct >= 0) ip = ip.substring(0, pct);
            // Host candidates: type preference 126, local preference by order
            long priority = (126L << 24) | ((65535L - foundation) << 8) | 255;
            s.append("a=candidate:").append(foundation).append(" 1 udp ").append(priority).append(' ')
                .append(ip).append(' ').append(a.getPort()).append(" typ host\r\n");
            foundation++;
        }
        s.append("a=end-of-candidates\r\n");
    }

    /** What the server answered. */
    static final class Answer {
        String ufrag, pwd, fingerprint, setup;
        boolean iceLite;
        /** Payload types it took, -1 for a rejected or missing section. */
        int videoPt = -1, audioPt = -1;
        /** Its UDP candidates, best first. */
        final List<Candidate> candidates = new ArrayList<>();
    }

    static final class Candidate {
        final String host;
        final int port;
        final long priority;

        Candidate(String host, int port, long priority) {
            this.host = host;
            this.port = port;
            this.priority = priority;
        }
    }

    static Answer parse(String sdp) {
        Answer a = new Answer();
        String kind = null;
        int port = -1;
        String mediaAddress = null;
        int h264 = -1, opus = -1;
        for (String raw : sdp.split("\r?\n")) {
            String line = raw.trim();
            if (line.startsWith("m=")) {
                finish(a, kind, port, h264, opus);
                String[] f = line.substring(2).split(" ");
                kind = f[0];
                port = f.length > 1 ? parseInt(f[1]) : 0;
                h264 = opus = -1;
            } else if (line.startsWith("c=") && kind != null) {
                String[] f = line.split(" ");
                if (f.length >= 3) mediaAddress = f[2];
                if (mediaAddress != null && !"0.0.0.0".equals(mediaAddress) && port > 9) {
                    a.candidates.add(new Candidate(mediaAddress, port, 0));
                }
            } else if (line.startsWith("a=")) {
                String attr = line.substring(2);
                int colon = attr.indexOf(':');
                String name = colon < 0 ? attr : attr.substring(0, colon), value = colon < 0 ? "" : attr.substring(colon + 1);
                switch (name) {
                    case "ice-ufrag": if (a.ufrag == null) a.ufrag = value; break;
                    case "ice-pwd": if (a.pwd == null) a.pwd = value; break;
                    case "ice-lite": a.iceLite = true; break;
                    case "setup": if (a.setup == null) a.setup = value; break;
                    case "fingerprint": {
                        String[] f = value.split(" ");
                        if (f.length == 2 && "sha-256".equalsIgnoreCase(f[0]) && a.fingerprint == null) a.fingerprint = f[1].toUpperCase(Locale.ROOT);
                        break;
                    }
                    case "rtpmap": {
                        String[] f = value.split(" ");
                        if (f.length < 2) break;
                        int pt = parseInt(f[0]);
                        String codec = f[1].toLowerCase(Locale.ROOT);
                        if (codec.startsWith("h264/") && h264 < 0) h264 = pt;
                        if (codec.startsWith("opus/") && opus < 0) opus = pt;
                        break;
                    }
                    case "candidate": {
                        // foundation component transport priority address port typ type
                        String[] f = value.split(" ");
                        if (f.length >= 8 && "udp".equalsIgnoreCase(f[2]) && "1".equals(f[1]) && !f[4].endsWith(".local")) {
                            Candidate c = new Candidate(f[4], parseInt(f[5]), parseLong(f[3]));
                            boolean known = false;
                            for (Candidate k : a.candidates) known |= k.host.equals(c.host) && k.port == c.port;
                            if (!known) a.candidates.add(c);
                        }
                        break;
                    }
                    default:
                }
            }
        }
        finish(a, kind, port, h264, opus);
        java.util.Collections.sort(a.candidates, (x, y) -> Long.compare(y.priority, x.priority));
        return a;
    }

    private static void finish(Answer a, String kind, int port, int h264, int opus) {
        if (kind == null || port == 0) return;
        if ("video".equals(kind) && h264 >= 0) a.videoPt = h264;
        if ("audio".equals(kind) && opus >= 0) a.audioPt = opus;
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return -1; }
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    /** The SPS's profile, constraints and level as six hex digits, for profile-level-id. */
    static String profileLevel(byte[] sps) {
        if (sps == null || sps.length < 4) return "42e01f";
        return String.format(Locale.ROOT, "%02x%02x%02x", sps[1] & 0xff, sps[2] & 0xff, sps[3] & 0xff);
    }
}
