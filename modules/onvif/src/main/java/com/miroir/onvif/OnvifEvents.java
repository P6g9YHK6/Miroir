package com.miroir.onvif;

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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ONVIF events for the motion sensor, the PullPoint way: a client makes a subscription, then asks
 * it for news again and again, each ask waiting until something happens or its time runs out.
 * Every subscription starts with the current state, and gets each change after that.
 */
final class OnvifEvents {

    static final String TOPIC = "tns1:RuleEngine/CellMotionDetector/Motion";
    static final int MAX_SUBSCRIPTIONS = 10;
    /** The longest a pull waits for news, and how long a subscription lives when the client doesn't say. */
    static final long MAX_WAIT_MS = 60_000, DEFAULT_LIFE_MS = 10 * 60_000, MAX_LIFE_MS = 24 * 3_600_000L;

    private static final class Subscription {
        long expiresMs;
        final ArrayDeque<String> news = new ArrayDeque<>();
    }

    private final Map<String, Subscription> subscriptions = new LinkedHashMap<>();
    private boolean motion;

    /** The motion state changed: every subscription hears of it. */
    synchronized void motion(boolean on, long nowMs) {
        if (on == motion) return;
        motion = on;
        for (Subscription s : subscriptions.values()) add(s, message(on, "Changed", nowMs));
        notifyAll();
    }

    synchronized boolean motion() { return motion; }

    /** A new subscription, or null when there are already as many as the phone keeps. */
    synchronized String subscribe(long lifeMs, long nowMs) {
        expire(nowMs);
        if (subscriptions.size() >= MAX_SUBSCRIPTIONS) return null;
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        Subscription s = new Subscription();
        s.expiresMs = nowMs + life(lifeMs);
        add(s, message(motion, "Initialized", nowMs));
        subscriptions.put(id, s);
        return id;
    }

    /** When the subscription ends, or 0 if there is none by that name. */
    synchronized long expiresMs(String id) {
        Subscription s = subscriptions.get(id);
        return s == null ? 0 : s.expiresMs;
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
    synchronized boolean synchronize(String id, long nowMs) {
        Subscription s = subscriptions.get(id);
        if (s == null) return false;
        add(s, message(motion, "Initialized", nowMs));
        notifyAll();
        return true;
    }

    /**
     * Waits up to {@code waitMs} for news on the subscription and takes up to {@code limit} of
     * them. Null if there is no such subscription (it ended, or was never made).
     */
    synchronized List<String> pull(String id, long waitMs, int limit) throws InterruptedException {
        long end = System.currentTimeMillis() + Math.max(0, Math.min(waitMs, MAX_WAIT_MS));
        while (true) {
            long now = System.currentTimeMillis();
            expire(now);
            Subscription s = subscriptions.get(id);
            if (s == null) return null;
            if (!s.news.isEmpty() || now >= end) {
                List<String> out = new ArrayList<>();
                while (!s.news.isEmpty() && out.size() < Math.max(1, limit)) out.add(s.news.poll());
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

    /** One notification, as ONVIF cameras send it for their cell motion detector. */
    static String message(boolean motion, String operation, long nowMs) {
        return "<wsnt:NotificationMessage>"
            + "<wsnt:Topic Dialect=\"http://www.onvif.org/ver10/tev/topicExpression/ConcreteSet\">" + TOPIC + "</wsnt:Topic>"
            + "<wsnt:Message><tt:Message UtcTime=\"" + time(nowMs) + "\" PropertyOperation=\"" + operation + "\">"
            + "<tt:Source><tt:SimpleItem Name=\"VideoSourceConfigurationToken\" Value=\"screen_config\"/>"
            + "<tt:SimpleItem Name=\"VideoAnalyticsConfigurationToken\" Value=\"motion\"/>"
            + "<tt:SimpleItem Name=\"Rule\" Value=\"MotionDetection\"/></tt:Source>"
            + "<tt:Data><tt:SimpleItem Name=\"IsMotion\" Value=\"" + motion + "\"/></tt:Data>"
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
            + "</tt:MessageDescription></Motion></CellMotionDetector></tns1:RuleEngine></wstop:TopicSet>";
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
