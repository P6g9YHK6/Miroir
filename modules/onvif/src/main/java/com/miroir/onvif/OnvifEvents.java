package com.miroir.onvif;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ONVIF events for the motion sensor, both ways ONVIF has. PullPoint: a client makes a
 * subscription, then asks it for news again and again, each ask waiting until something happens
 * or its time runs out. Push (WS-BaseNotification Subscribe): the phone posts each change to the
 * address the client gave. Every subscription starts with the current state, and gets each change
 * after that, on the two motion topics NVRs read.
 */
final class OnvifEvents {

    /** The analytics cell motion detector: Home Assistant, Agent DVR and Blue Iris read it. */
    static final String TOPIC = "tns1:RuleEngine/CellMotionDetector/Motion";
    /** The basic motion alarm of the Imaging spec, mandatory in Profile T: Scrypted ends motion on it. */
    static final String ALARM = "tns1:VideoSource/MotionAlarm";
    static final String[] TOPICS = {TOPIC, ALARM};
    static final int ALL = (1 << TOPICS.length) - 1;
    /** Pull and push together. */
    static final int MAX_SUBSCRIPTIONS = 10;
    /** The longest a pull waits for news, and how long a subscription lives when the client doesn't say. */
    static final long MAX_WAIT_MS = 60_000, DEFAULT_LIFE_MS = 10 * 60_000, MAX_LIFE_MS = 24 * 3_600_000L;
    /** A push consumer that failed this many times in a row, or fell this far behind, is dropped. */
    static final int MAX_FAILURES = 3, MAX_PENDING = 10;
    static final int PUSH_TIMEOUT_MS = 3_000;

    /** Posts one SOAP message to a consumer; true if it took it (a 2xx answer). */
    interface Sender {
        boolean post(String url, String body);
    }

    private static final class Subscription {
        long expiresMs;
        final int topics;
        /** Where its news is posted; null for a pull point. */
        final String consumer;
        /** Its own address, named in each notification it is posted. */
        final String address;
        int failures, pending;
        final ArrayDeque<String> news = new ArrayDeque<>();

        Subscription(int topics, String consumer, String address) {
            this.topics = topics;
            this.consumer = consumer;
            this.address = address;
        }
    }

    private final Map<String, Subscription> subscriptions = new LinkedHashMap<>();
    private final Sender sender;
    private final Executor pusher;
    private boolean motion;

    OnvifEvents() {
        this(OnvifEvents::httpPost, Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "onvif-push");
            t.setDaemon(true);
            return t;
        }));
    }

    /** {@code pusher} runs the posts, in order, away from the thread that saw the motion. */
    OnvifEvents(Sender sender, Executor pusher) {
        this.sender = sender;
        this.pusher = pusher;
    }

    /** The motion state changed: every subscription hears of it. */
    void motion(boolean on, long nowMs) {
        List<Runnable> posts = new ArrayList<>();
        synchronized (this) {
            if (on == motion) return;
            motion = on;
            for (Map.Entry<String, Subscription> e : new ArrayList<>(subscriptions.entrySet())) {
                tell(e.getKey(), e.getValue(), "Changed", nowMs, posts);
            }
            notifyAll();
        }
        for (Runnable r : posts) pusher.execute(r);
    }

    synchronized boolean motion() { return motion; }

    /** A new pull point, or null when there are already as many subscriptions as the phone keeps. */
    String subscribe(long lifeMs, int topics, long nowMs) {
        return subscribe(lifeMs, topics, null, null, nowMs);
    }

    /**
     * A new subscription, or null when there are already as many as the phone keeps. With a
     * {@code consumer}, news is posted there, and {@code base} + the id is its own address.
     */
    String subscribe(long lifeMs, int topics, String consumer, String base, long nowMs) {
        List<Runnable> posts = new ArrayList<>();
        String id;
        synchronized (this) {
            expire(nowMs);
            if (subscriptions.size() >= MAX_SUBSCRIPTIONS) return null;
            id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            Subscription s = new Subscription(topics == 0 ? ALL : topics, consumer,
                consumer == null ? null : base + Onvif.EVENTS_PATH + id);
            s.expiresMs = nowMs + life(lifeMs);
            subscriptions.put(id, s);
            tell(id, s, "Initialized", nowMs, posts);
        }
        for (Runnable r : posts) pusher.execute(r);
        return id;
    }

    /** When the subscription ends, or 0 if there is none by that name. */
    synchronized long expiresMs(String id) {
        Subscription s = subscriptions.get(id);
        return s == null ? 0 : s.expiresMs;
    }

    /** True if the subscription posts its news rather than waiting for pulls. */
    synchronized boolean pushes(String id) {
        Subscription s = subscriptions.get(id);
        return s != null && s.consumer != null;
    }

    /** A new end for the subscription; false if there is none by that name. */
    synchronized boolean renew(String id, long lifeMs, long nowMs) {
        expire(nowMs);
        Subscription s = subscriptions.get(id);
        if (s == null) return false;
        s.expiresMs = nowMs + life(lifeMs);
        return true;
    }

    synchronized boolean unsubscribe(String id) {
        boolean had = subscriptions.remove(id) != null;
        notifyAll();
        return had;
    }

    /** Sends the current state again, as ONVIF's SetSynchronizationPoint asks. */
    boolean synchronize(String id, long nowMs) {
        List<Runnable> posts = new ArrayList<>();
        synchronized (this) {
            Subscription s = subscriptions.get(id);
            if (s == null) return false;
            tell(id, s, "Initialized", nowMs, posts);
            notifyAll();
        }
        for (Runnable r : posts) pusher.execute(r);
        return true;
    }

    /**
     * Waits up to {@code waitMs} for news on the pull point and takes up to {@code limit} of
     * them. Null if there is no such pull point (it ended, was never made, or pushes). A pull
     * keeps the subscription alive for at least its wait after it answers, as ONVIF Core asks.
     */
    synchronized List<String> pull(String id, long waitMs, int limit) throws InterruptedException {
        long wait = Math.max(0, Math.min(waitMs, MAX_WAIT_MS));
        long end = System.currentTimeMillis() + wait;
        while (true) {
            long now = System.currentTimeMillis();
            expire(now);
            Subscription s = subscriptions.get(id);
            if (s == null || s.consumer != null) return null;
            if (!s.news.isEmpty() || now >= end) {
                List<String> out = new ArrayList<>();
                while (!s.news.isEmpty() && out.size() < Math.max(1, limit)) out.add(s.news.poll());
                s.expiresMs = Math.max(s.expiresMs, now + wait);
                return out;
            }
            wait(Math.min(end - now, 1_000));
        }
    }

    synchronized int count() { return subscriptions.size(); }

    synchronized void clear() {
        subscriptions.clear();
        notifyAll();
    }

    /** The state, as one message per topic the subscription has: queued, or a post to make. */
    private void tell(String id, Subscription s, String operation, long nowMs, List<Runnable> posts) {
        if (s.consumer == null) {
            for (int i = 0; i < TOPICS.length; i++) {
                if ((s.topics & (1 << i)) != 0) add(s, message(TOPICS[i], motion, operation, nowMs));
            }
            return;
        }
        if (s.pending >= MAX_PENDING) {
            // A consumer that doesn't answer shouldn't make the phone keep everything
            subscriptions.remove(id);
            return;
        }
        StringBuilder b = new StringBuilder("<wsnt:Notify>");
        String ref = "<wsnt:NotificationMessage><wsnt:SubscriptionReference><wsa:Address>" + Onvif.xml(s.address)
            + "</wsa:Address></wsnt:SubscriptionReference>";
        for (int i = 0; i < TOPICS.length; i++) {
            if ((s.topics & (1 << i)) != 0) {
                b.append(message(TOPICS[i], motion, operation, nowMs).replace("<wsnt:NotificationMessage>", ref));
            }
        }
        String body = Onvif.envelope(b.append("</wsnt:Notify>").toString(),
            "http://docs.oasis-open.org/wsn/bw-2/NotificationConsumer/Notify");
        s.pending++;
        posts.add(() -> delivered(id, s, sender.post(s.consumer, body)));
    }

    private synchronized void delivered(String id, Subscription s, boolean ok) {
        s.pending--;
        s.failures = ok ? 0 : s.failures + 1;
        if (s.failures >= MAX_FAILURES && subscriptions.get(id) == s) subscriptions.remove(id);
    }

    private static void add(Subscription s, String message) {
        // A client that stopped asking shouldn't make the phone keep everything
        if (s.news.size() >= 100) s.news.poll();
        s.news.add(message);
    }

    private void expire(long nowMs) {
        for (Iterator<Subscription> it = subscriptions.values().iterator(); it.hasNext(); ) {
            if (it.next().expiresMs <= nowMs) it.remove();
        }
    }

    private static long life(long ms) {
        return ms <= 0 ? DEFAULT_LIFE_MS : Math.min(ms, MAX_LIFE_MS);
    }

    /**
     * The topics a subscription's filter asks for, as bits of {@link #TOPICS}: all without a
     * filter, 0 if it names none of them. Each "|" part is a topic or a branch of topics
     * ("tns1:RuleEngine//." or "tns1:VideoSource"), whatever the client's namespace prefix.
     */
    static int topics(String expression) {
        if (expression == null || expression.trim().isEmpty()) return ALL;
        int bits = 0;
        for (String part : expression.split("\\|")) {
            String want = bare(part.trim().replaceAll("/*\\.$", "").replaceAll("/+$", ""));
            if (want.isEmpty()) continue;
            for (int i = 0; i < TOPICS.length; i++) {
                String t = bare(TOPICS[i]);
                if (t.equals(want) || t.startsWith(want + "/")) bits |= 1 << i;
            }
        }
        return bits;
    }

    /** A topic path without namespace prefixes: "tns1:A/B" is "A/B". */
    private static String bare(String topic) {
        StringBuilder b = new StringBuilder();
        for (String step : topic.split("/", -1)) {
            if (b.length() > 0) b.append('/');
            b.append(step.substring(step.indexOf(':') + 1));
        }
        return b.toString();
    }

    /** One notification, as ONVIF cameras send it for the topic. */
    static String message(String topic, boolean motion, String operation, long nowMs) {
        boolean alarm = ALARM.equals(topic);
        return "<wsnt:NotificationMessage>"
            + "<wsnt:Topic Dialect=\"http://www.onvif.org/ver10/tev/topicExpression/ConcreteSet\">" + topic + "</wsnt:Topic>"
            + "<wsnt:Message><tt:Message UtcTime=\"" + time(nowMs) + "\" PropertyOperation=\"" + operation + "\">"
            + (alarm
                ? "<tt:Source><tt:SimpleItem Name=\"Source\" Value=\"screen\"/></tt:Source>"
                    + "<tt:Data><tt:SimpleItem Name=\"State\" Value=\"" + motion + "\"/></tt:Data>"
                : "<tt:Source><tt:SimpleItem Name=\"VideoSourceConfigurationToken\" Value=\"screen_config\"/>"
                    + "<tt:SimpleItem Name=\"VideoAnalyticsConfigurationToken\" Value=\"motion\"/>"
                    + "<tt:SimpleItem Name=\"Rule\" Value=\"MotionDetection\"/></tt:Source>"
                    + "<tt:Data><tt:SimpleItem Name=\"IsMotion\" Value=\"" + motion + "\"/></tt:Data>")
            + "</tt:Message></wsnt:Message></wsnt:NotificationMessage>";
    }

    /** The events the phone has, for GetEventProperties. */
    static String topicSet() {
        return "<wstop:TopicSet><tns1:RuleEngine wstop:topic=\"false\"><CellMotionDetector wstop:topic=\"false\">"
            + "<Motion wstop:topic=\"true\"><tt:MessageDescription IsProperty=\"true\"><tt:Source>"
            + "<tt:SimpleItemDescription Name=\"VideoSourceConfigurationToken\" Type=\"tt:ReferenceToken\"/>"
            + "<tt:SimpleItemDescription Name=\"VideoAnalyticsConfigurationToken\" Type=\"tt:ReferenceToken\"/>"
            + "<tt:SimpleItemDescription Name=\"Rule\" Type=\"xs:string\"/></tt:Source>"
            + "<tt:Data><tt:SimpleItemDescription Name=\"IsMotion\" Type=\"xs:boolean\"/></tt:Data>"
            + "</tt:MessageDescription></Motion></CellMotionDetector></tns1:RuleEngine>"
            + "<tns1:VideoSource wstop:topic=\"false\"><MotionAlarm wstop:topic=\"true\">"
            + "<tt:MessageDescription IsProperty=\"true\"><tt:Source>"
            + "<tt:SimpleItemDescription Name=\"Source\" Type=\"tt:ReferenceToken\"/></tt:Source>"
            + "<tt:Data><tt:SimpleItemDescription Name=\"State\" Type=\"xs:boolean\"/></tt:Data>"
            + "</tt:MessageDescription></MotionAlarm></tns1:VideoSource></wstop:TopicSet>";
    }

    /**
     * A consumer address the phone will post to: plain http with a host, or null. Https would
     * need the NVR's certificate trusted, and NVRs on the network give http addresses.
     */
    static String consumer(String address) {
        if (address == null) return null;
        try {
            URI u = new URI(address.trim());
            if (!"http".equalsIgnoreCase(u.getScheme()) || u.getHost() == null || u.getHost().isEmpty()) return null;
            return u.toString();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /** A plain HTTP/1.1 POST over a socket, with short timeouts: true on a 2xx answer. */
    static boolean httpPost(String url, String body) {
        try {
            URI u = new URI(url);
            String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
            if (u.getRawQuery() != null) path += "?" + u.getRawQuery();
            int port = u.getPort() > 0 ? u.getPort() : 80;
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(u.getHost(), port), PUSH_TIMEOUT_MS);
                socket.setSoTimeout(PUSH_TIMEOUT_MS);
                OutputStream out = socket.getOutputStream();
                String host = u.getHost().contains(":") ? "[" + u.getHost() + "]" : u.getHost();
                out.write(("POST " + path + " HTTP/1.1\r\nHost: " + host + ":" + port
                    + "\r\nContent-Type: " + Onvif.CONTENT_TYPE + "\r\nContent-Length: " + data.length
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(data);
                out.flush();
                BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                String status = in.readLine();
                if (status == null) return false;
                String[] parts = status.split(" ");
                return parts.length >= 2 && parts[1].length() == 3 && parts[1].charAt(0) == '2';
            }
        } catch (IOException | URISyntaxException | IllegalArgumentException e) {
            return false;
        }
    }

    static String time(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    private static final Pattern DURATION =
        Pattern.compile("^P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?)?$");

    /**
     * A time span the way ONVIF writes it: a duration ("PT60S", "PT1M") or an end time, which
     * counts from now. 0 when missing or not understood.
     */
    static long spanMs(String s, long nowMs) {
        if (s == null || s.trim().isEmpty()) return 0;
        String t = s.trim();
        Matcher m = DURATION.matcher(t);
        if (m.matches() && t.length() > 1 && !t.equals("PT")) {
            double seconds = 0;
            if (m.group(1) != null) seconds += Long.parseLong(m.group(1)) * 86_400d;
            if (m.group(2) != null) seconds += Long.parseLong(m.group(2)) * 3_600d;
            if (m.group(3) != null) seconds += Long.parseLong(m.group(3)) * 60d;
            if (m.group(4) != null) seconds += Double.parseDouble(m.group(4));
            return (long) (seconds * 1000);
        }
        Long at = Onvif.parseTime(t);
        return at == null ? 0 : Math.max(0, at - nowMs);
    }
}
