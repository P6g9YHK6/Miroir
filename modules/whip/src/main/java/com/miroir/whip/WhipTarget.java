package com.miroir.whip;

import com.miroir.core.ErrorReporter;
import com.miroir.core.Hub;
import com.miroir.core.Modules;
import com.miroir.core.Part;
import com.miroir.core.Push;
import com.miroir.core.Rtp;
import com.miroir.core.Rtsp;

import java.io.IOException;
import java.net.URL;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * WHIP (RFC 9725): the stream pushed to a WebRTC server, H.264 and Opus. Connects while the
 * stream runs, and again after a cut, waiting longer each time up to half a minute.
 */
public final class WhipTarget implements Push {
    static final long FIRST_WAIT_MS = 2000, LONGEST_WAIT_MS = 30_000, SETTLED_MS = 30_000;

    private final SecureRandom random = new SecureRandom();
    private volatile Hub hub;
    private volatile String url, token;
    private volatile State state = State.OFF;
    private volatile String detail = "";
    private volatile Thread worker;
    private final java.util.concurrent.atomic.AtomicLong bytes = new java.util.concurrent.atomic.AtomicLong();
    private long kbps, kbpsAt, kbpsBytes;
    private volatile WhipSession session;
    private volatile WhipMedia media;


    @Override public String id() { return "whip"; }
    /** Its settings under the names they always had; a push's also as push_ and its id. */
    @Override public java.util.List<com.miroir.core.Setting> settings() { return java.util.Arrays.asList(com.miroir.core.Setting.toggle("whip", null, false, "push_whip").hint("whip_hint").view("switch_whip"), com.miroir.core.Setting.text("whip_url", "whip_url", true, "push_whip_url").example("whip_url_example").schemes("https://", "http://").view("edit_whip_url"), com.miroir.core.Setting.secret("whip_token", "whip_token", "push_whip_key").view("edit_whip_token"), com.miroir.core.Setting.status("state").view("tv_whip_status")); }
    @Override public String label() { return "WHIP"; }
    @Override public String title(android.content.Context c) { return com.miroir.core.Words.get(c, "whip_label"); }

    @Override public Map<String, List<String>> plays() {
        return Collections.singletonMap("rtp", Arrays.asList("h264", "opus"));
    }

    /** It sends what the rtp module cuts into packets. */
    @Override public List<String> needs() { return Collections.singletonList("rtp"); }

    @Override public List<Part.Use> worksWith() {
        return Part.Use.list(new Part.Use("MediaMTX", "", true),
            new Part.Use("Cloudflare Stream, LiveKit, Janus", "", false));
    }

    @Override public void attach(Hub hub) { this.hub = hub; }

    @Override public void detach() {
        stop();
        hub = null;
    }

    @Override public State state() { return state; }

    @Override public String error() { return state == State.RETRYING ? detail : null; }

    /** What it sent since the last look, at most a second or so back. */
    @Override public synchronized long kbps() {
        long now = System.currentTimeMillis(), b = bytes.get();
        if (now - kbpsAt >= 900) {
            kbps = kbpsAt == 0 ? 0 : (b - kbpsBytes) * 8 / Math.max(1, now - kbpsAt);
            kbpsAt = now;
            kbpsBytes = b;
        }
        return kbps;
    }

    /** Pushes to {@code url} with the Bearer {@code token}, or moves there; stops with an empty url. */
    @Override public void start(String url, String token) {
        Hub h = hub;
        start(url, token, h != null ? h.rtpFeed() : null);
    }

    synchronized void start(String url, String token, Rtsp.Feed feed) {
        String u = url == null ? "" : url.trim(), t = token == null ? "" : token.trim();
        if (worker != null && u.equals(this.url) && t.equals(this.token)) return;
        stop();
        if (u.isEmpty() || feed == null) return;
        this.url = u;
        this.token = t;
        state = State.CONNECTING;
        detail = "";
        Hub h = hub;
        if (h != null) {
            try {
                // H.264, the capture and the sound stay on while it pushes
                if (!feed.soundOnly()) h.needH264(id(), true);
                h.pushing(id(), true);
            } catch (RuntimeException ignored) {
                // the service is going
            }
        }
        Thread w = new Thread(() -> loop(feed), "Whip");
        w.setDaemon(true);
        worker = w;
        w.start();
    }

    @Override public synchronized void stop() {
        Thread t = worker;
        worker = null;
        state = State.OFF;
        detail = "";
        if (t == null) return;
        t.interrupt();
        end();
        Hub h = hub;
        if (h == null) return;
        try {
            h.pushing(id(), false);
            h.needH264(id(), false);
        } catch (RuntimeException ignored) {
            // the service is going: the codec goes with it
        }
    }

    /** While this thread is the one pushing. */
    private boolean on() { return worker == Thread.currentThread(); }

    /** Hangs up the session now; the DELETE goes on its own thread. */
    private void end() {
        WhipMedia m = media;
        if (m != null) m.close();
        WhipSession s = session;
        session = null;
        if (s == null) return;
        s.close();
        String location = s.location, t = token;
        if (location != null) {
            Thread d = new Thread(() -> WhipHttp.delete(location, t), "WhipDelete");
            d.setDaemon(true);
            d.start();
        }
    }

    private void loop(Rtsp.Feed feed) {
        long wait = FIRST_WAIT_MS;
        while (on() && !Thread.currentThread().isInterrupted()) {
            long started = System.currentTimeMillis();
            state = State.CONNECTING;
            String why;
            try {
                why = once(feed);
            } catch (IOException e) {
                why = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            } catch (InterruptedException e) {
                break;
            } catch (RuntimeException e) {
                why = e.toString();
                ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "WHIP error: " + why, e);
            }
            if (!on()) break;
            end();
            if (why == null) {
                // The encoder or the recording started again: a new session for the new stream, at once
                ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "WHIP: the stream changed, connecting again");
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    break;
                }
                continue;
            }
            if (System.currentTimeMillis() - started > SETTLED_MS) wait = FIRST_WAIT_MS;
            state = State.RETRYING;
            detail = why;
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "WHIP: " + why + ", again in " + wait / 1000 + " s");
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                break;
            }
            wait = Math.min(LONGEST_WAIT_MS, wait * 2);
        }
    }

    /** One session, from the offer to its end; why it ended, null when the stream's feed did. */
    private String once(Rtsp.Feed feed) throws IOException, InterruptedException {
        String endpoint = url;
        if (endpoint == null || endpoint.isEmpty()) throw new IOException("No WHIP URL");
        String host;
        try {
            host = new URL(endpoint).getHost();
        } catch (java.net.MalformedURLException e) {
            // Not its text: a URL may hold a stream key
            throw new IOException("Not a valid URL");
        }
        Rtp rtp = rtp();
        if (rtp == null) throw new IOException("No RTP module");
        boolean video = !feed.soundOnly();
        Hub.Video v = video ? feed.awaitVideo(10_000) : null;
        if (video && v == null) throw new IOException("No H.264 from the encoder");
        // WebRTC here is H.264: a picture in H.265 isn't sent
        if (video && !v.config.isH264()) throw new IOException("WHIP takes H.264 only: pick H.264 in Picture");
        // Sound that is starting again (a new recording) has no codec for a moment
        for (int i = 0; i < 15 && feed.audioCodec() == null; i++) Thread.sleep(100);
        boolean audio = "opus".equals(feed.audioCodec());
        if (!video && !audio) throw new IOException("Sound only, without Opus: nothing to send");

        WhipSession s = new WhipSession(bytes);
        synchronized (this) {
            if (!on()) {
                s.close();
                return "Stopped";
            }
            session = s;
        }
        Dtls dtls = new BcDtls();
        Sdp.Offer o = new Sdp.Offer();
        o.ufrag = s.ufrag();
        o.pwd = s.pwd();
        o.fingerprint = dtls.fingerprint();
        o.profileLevel = video ? Sdp.profileLevel(v.sps) : null;
        o.audio = audio;
        o.audioChannels = Math.max(1, feed.audioChannels());
        int videoSsrc = random.nextInt(), audioSsrc = random.nextInt();
        o.videoSsrc = videoSsrc & 0xffffffffL;
        o.audioSsrc = audioSsrc & 0xffffffffL;
        o.candidates.addAll(s.hostCandidates());

        WhipHttp.Session http = WhipHttp.post(endpoint, token, Sdp.offer(o));
        s.location = http.location;
        if (!on()) {
            WhipHttp.delete(http.location, token);
            return "Stopped";
        }
        Sdp.Answer a = Sdp.parse(http.answer);
        boolean sendVideo = video && a.videoPt >= 0, sendAudio = audio && a.audioPt >= 0;
        if (!sendVideo && !sendAudio) throw new IOException("The server took no track");
        s.connect(a, dtls);

        Rtp.Track vt = sendVideo ? rtp.track(a.videoPt, 90_000, videoSsrc, random.nextInt(0x10000)) : null;
        Rtp.Track at = sendAudio ? rtp.track(a.audioPt, 48_000, audioSsrc, random.nextInt(0x10000)) : null;
        WhipMedia m = new WhipMedia(sendVideo ? feed.videoFeed() : null, vt, sendAudio ? feed.audioFeed() : null, at,
            this::keyframe, random.nextLong());
        media = m;
        state = State.LIVE;
        detail = host;
        ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "WHIP live to " + host
            + (sendVideo ? "" : ", sound only") + (sendAudio ? "" : ", no sound"));
        s.stream(m);
        if (s.failure != null) return s.failure;
        // Its socket gone, the session ended itself; otherwise the feed closed for a new stream
        return s.closedByItself() ? "Disconnected" : null;
    }

    private void keyframe() {
        Hub h = hub;
        if (h != null) h.requestKeyframe();
    }

    private static Rtp rtp() {
        return Modules.first(Rtp.class);
    }
}
