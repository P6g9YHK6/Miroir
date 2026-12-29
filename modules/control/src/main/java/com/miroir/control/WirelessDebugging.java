package com.miroir.control;

import com.miroir.core.ErrorReporter;
import com.miroir.core.RemoteControl.Wireless;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.bouncycastle.asn1.ASN1EncodableVector;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.DERBitString;
import org.bouncycastle.asn1.DERNull;
import org.bouncycastle.asn1.DERSequence;
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.asn1.x509.TBSCertificate;
import org.bouncycastle.asn1.x509.Time;
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;

/**
 * Remote control through Android's wireless debugging. The user pairs Miroir with this same phone
 * once; after that it starts {@link ControlHelper} there whenever something holds it open, and
 * sends it what viewers do. Nothing here runs, and no key exists, before the user has paired.
 */
public final class WirelessDebugging {


    private static final String KEY_FILE = "debugging.key", CERT_FILE = "debugging.crt";
    private static final String ADB_WIFI = "adb_wifi_enabled";
    /** The app's settings, where "turn wireless debugging on by itself" is kept */
    public static final String PREFS = "miroir_settings", KEY_AUTO = "wireless_auto";
    /** Whether a stream runs: taking the permission back ends the app, so not during one */
    public interface Flag { boolean get(); }
    public static volatile Flag streamActive = () -> false;
    private static final long FIND_MS = 10_000;

    private static final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "WirelessDebugging");
        t.setDaemon(true);
        return t;
    });
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Set<Object> holders = new HashSet<>();

    private static volatile Wireless state = Wireless.OFF;
    // Holds only the application context
    @SuppressLint("StaticFieldLeak")
    private static volatile Remote remote;
    private static ScheduledFuture<?> retry;
    private static int failures;
    private static Link link;

    private WirelessDebugging() {}

    /** The helper, while it runs. */
    static InputBackend input() { return remote; }

    public static boolean isSupported() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R; }

    public static boolean isSetUp(Context c) { return isSupported() && new File(c.getNoBackupFilesDir(), CERT_FILE).exists(); }

    public static Wireless state(Context c) {
        if (!isSupported()) return Wireless.UNSUPPORTED;
        return isSetUp(c) ? state : Wireless.NOT_SET_UP;
    }

    /** Keeps the helper running until {@link #release}, if it has been set up. */
    public static void hold(Context context, Object holder) {
        Context app = context.getApplicationContext();
        synchronized (holders) { holders.add(holder); }
        if (!isSetUp(app)) return;
        worker.execute(() -> { failures = 0; connect(app, true); });
    }

    public static void release(Object holder) {
        synchronized (holders) {
            if (!holders.remove(holder) || !holders.isEmpty()) return;
        }
        worker.execute(() -> { if (!isHeld()) { disconnect(); set(Wireless.OFF); } });
    }

    private static boolean isHeld() { synchronized (holders) { return !holders.isEmpty(); } }

    private static void set(Wireless s) {
        if (state == s) return;
        state = s;
        main.post(InputSources::changed);
    }

    // ---- Wireless debugging itself ----

    public static boolean isDebuggingOn(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), ADB_WIFI, 0) == 1;
        } catch (RuntimeException e) {
            // Hidden on this phone: looking for it will tell
            return true;
        }
    }

    /**
     * Android's debugging service, which runs while USB or wireless debugging is on. Android 17
     * tells apps that both are off whatever the truth, but not this. Null if this is hidden too.
     */
    public static Boolean isServiceRunning() {
        try {
            String s = (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "init.svc.adbd");
            return s == null || s.isEmpty() ? null : s.equals("running");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    public static boolean canTurnOnDebugging(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Gives Miroir the permission to switch wireless debugging on, over the open connection. */
    public static void allowTurnOn(Context context, Runnable done) {
        Context app = context.getApplicationContext();
        worker.execute(() -> {
            try {
                if (link != null && link.isConnected()) run(link, "pm grant " + app.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS");
            } catch (Exception e) {
                warn("Permission not given", e);
            }
            main.post(done);
        });
    }

    private static void run(Link l, String command) throws Exception {
        try (AdbStream s = l.openStream("exec:" + command)) {
            byte[] b = new byte[1024];
            InputStream in = s.openInputStream();
            while (in.read(b) > 0) { /* wait for it to end */ }
        } catch (IOException e) {
            // The library reports the normal end of a command this way too
        }
    }

    // ---- Connecting ----

    /** {@code mayTurnOn} only when something starts: turned off during a stream, it stays off. */
    private static void connect(Context app, boolean mayTurnOn) {
        if (retry != null) { retry.cancel(false); retry = null; }
        if (!isHeld() || remote != null || !isSetUp(app)) return;
        set(Wireless.CONNECTING);
        Wireless failed = Wireless.NOT_FOUND;
        try {
            if (!isDebuggingOn(app) && mayTurnOn && canTurnOnDebugging(app)
                    && app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTO, false)) {
                Settings.Global.putInt(app.getContentResolver(), ADB_WIFI, 1);
                Thread.sleep(1500);
            }
            // Off, or Android refused on a network the user hasn't allowed debugging on. Android
            // 17 always says off, so it's looked for unless it can't be there.
            if (!isDebuggingOn(app)) {
                failed = Wireless.DEBUGGING_OFF;
                if (Boolean.FALSE.equals(isServiceRunning())) throw new Failure(failed);
                set(failed);
            }
            if (link == null) link = new Link(app, true);
            if (!link.isConnected() && !link.connectTls(app, FIND_MS)) throw new Failure(failed);
            AdbStream s = link.openStream("exec:CLASSPATH=" + app.getApplicationInfo().sourceDir
                + " app_process /system/bin " + ControlHelper.class.getName() + " 2>/dev/null");
            Remote r = new Remote(app, s);
            failures = 0;
            remote = r;
            set(Wireless.ON);
            ErrorReporter.get().info(ErrorReporter.Source.SYSTEM, "Remote control through wireless debugging is on");
            return;
        } catch (Failure e) {
            failed = e.state;
        } catch (AdbPairingRequiredException e) {
            failed = Wireless.PAIRING_LOST;
        } catch (Exception e) {
            warn("Wireless debugging", e);
        }
        disconnect();
        set(failed);
        // It may come back by itself: the Wi-Fi returns, or the user turns it on
        if (isHeld() && failed != Wireless.PAIRING_LOST) {
            retry = worker.schedule(() -> connect(app, false), Math.min(30, 2L << Math.min(failures++, 4)), TimeUnit.SECONDS);
        }
    }

    private static void disconnect() {
        Remote r = remote;
        remote = null;
        if (r != null) r.close();
        if (link != null) {
            try { link.close(); } catch (IOException | RuntimeException ignored) {}
            link = null;
        }
    }

    /** The helper ended by itself, such as when wireless debugging is turned off. */
    private static void lost(Context app, Remote r) {
        worker.execute(() -> {
            if (remote != r) return;
            disconnect();
            set(Wireless.CONNECTING);
            main.post(InputSources::changed);
            connect(app, false);
        });
    }

    private static void warn(String what, Exception e) {
        ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, what + ": " + e);
    }

    private static final class Failure extends Exception {
        final Wireless state;
        Failure(Wireless state) { this.state = state; }
    }

    // ---- Setting up ----

    /** Pairs with the code Android shows. Blocks; throws if the code is wrong. */
    public static void pair(Context context, String host, int port, String code) throws Exception {
        Context app = context.getApplicationContext();
        try (Link l = new Link(app, false)) {
            if (!l.pair(host, port, code)) throw new IOException("Not paired");
            l.save(app);
        }
        worker.execute(() -> { disconnect(); failures = 0; state = Wireless.OFF; main.post(InputSources::changed); connect(app, false); });
    }

    /** Stops the helper, gives the extra permission back and deletes the key. */
    public static void remove(Context context, Runnable done) {
        Context app = context.getApplicationContext();
        worker.execute(() -> {
            // Revoking a permission ends the app, so it goes last, after everything is cleaned up
            Link l = link;
            boolean revoke = canTurnOnDebugging(app) && !streamActive.get() && l != null && l.isConnected();
            Remote r = remote;
            remote = null;
            if (r != null) r.close();
            for (String f : new String[]{CERT_FILE, KEY_FILE}) new File(app.getNoBackupFilesDir(), f).delete();
            state = Wireless.OFF;
            main.post(() -> { InputSources.changed(); done.run(); });
            if (revoke) {
                try { run(l, "pm revoke " + app.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS"); }
                catch (Exception e) { warn("Permission not given back", e); }
            }
            disconnect();
        });
    }

    /** Miroir's end of the debugging connection, and the key that proves who it is. */
    private static final class Link extends AbsAdbConnectionManager {
        private final PrivateKey key;
        private final Certificate cert;

        Link(Context c, boolean saved) throws Exception {
            setApi(Build.VERSION.SDK_INT);
            setHostAddress("127.0.0.1");
            setTimeout(FIND_MS, TimeUnit.MILLISECONDS);
            setThrowOnUnauthorised(true);
            if (saved || isSetUp(c)) {
                key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(load(c, KEY_FILE)));
                cert = parse(load(c, CERT_FILE));
            } else {
                KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
                g.initialize(2048);
                KeyPair pair = g.generateKeyPair();
                key = pair.getPrivate();
                cert = parse(selfSigned(pair));
            }
        }

        // The folder is private to the app and left out of backups
        void save(Context c) throws Exception {
            write(c, KEY_FILE, key.getEncoded());
            write(c, CERT_FILE, cert.getEncoded());
        }

        private static void write(Context c, String name, byte[] b) throws IOException {
            try (FileOutputStream f = new FileOutputStream(new File(c.getNoBackupFilesDir(), name))) { f.write(b); }
        }

        private static byte[] load(Context c, String name) throws IOException {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            try (InputStream f = new FileInputStream(new File(c.getNoBackupFilesDir(), name))) {
                byte[] b = new byte[4096];
                for (int n; (n = f.read(b)) > 0; ) all.write(b, 0, n);
            }
            return all.toByteArray();
        }

        private static Certificate parse(byte[] der) throws Exception {
            return CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
        }

        @Override protected PrivateKey getPrivateKey() { return key; }
        @Override protected Certificate getCertificate() { return cert; }
        // Shown in Android's list of paired devices
        @Override protected String getDeviceName() { return "Miroir"; }
    }

    static byte[] selfSigned(KeyPair pair) throws Exception {
        AlgorithmIdentifier rsa = new AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE);
        X500Name name = new X500Name("CN=Miroir");
        V3TBSCertificateGenerator g = new V3TBSCertificateGenerator();
        g.setSerialNumber(new ASN1Integer(BigInteger.ONE));
        g.setSignature(rsa);
        g.setIssuer(name);
        g.setSubject(name);
        long day = TimeUnit.DAYS.toMillis(1), now = System.currentTimeMillis();
        // English digits whatever the phone's language, or the date can't be read back
        g.setStartDate(new Time(new Date(now - day), Locale.ENGLISH));
        g.setEndDate(new Time(new Date(now + 36500 * day), Locale.ENGLISH));
        g.setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(pair.getPublic().getEncoded()));
        TBSCertificate body = g.generateTBSCertificate();
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(pair.getPrivate());
        s.update(body.getEncoded("DER"));
        ASN1EncodableVector v = new ASN1EncodableVector();
        v.add(body);
        v.add(rsa);
        v.add(new DERBitString(s.sign()));
        return new DERSequence(v).getEncoded("DER");
    }

    // ---- The running helper ----

    private interface Order { void write(DataOutputStream out) throws IOException; }

    /** Passes input on to {@link ControlHelper}. */
    private static final class Remote implements InputBackend {
        private final Context app;
        private final AdbStream stream;
        private final DataInputStream in;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final List<String> features;
        // Network writes mustn't hold up the main thread
        private final java.util.concurrent.ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "HelperSender");
            t.setDaemon(true);
            return t;
        });

        Remote(Context app, AdbStream stream) throws Exception {
            this.app = app;
            this.stream = stream;
            in = new DataInputStream(new BufferedInputStream(stream.openInputStream()));
            // A phone where the helper can't start must not block here for good
            ScheduledFuture<?> tooLong = Timeouts.after(FIND_MS, this::close);
            try {
                int matched = 0;
                for (int scanned = 0; matched < ControlHelper.HELLO.length(); scanned++) {
                    int b = in.read();
                    if (b < 0 || scanned > 1 << 16) throw new EOFException("The helper didn't start");
                    matched = b == ControlHelper.HELLO.charAt(matched) ? matched + 1 : b == ControlHelper.HELLO.charAt(0) ? 1 : 0;
                }
                if (in.readUnsignedByte() != ControlHelper.FEATURES) throw new IOException("Unexpected answer");
                features = Collections.unmodifiableList(Arrays.asList(ControlHelper.readText(in).split(",")));
            } catch (IOException | RuntimeException e) {
                close();
                throw e;
            } finally {
                tooLong.cancel(false);
            }
            Thread t = new Thread(this::listen, "HelperListener");
            t.setDaemon(true);
            t.start();
        }

        private void listen() {
            try {
                while (true) {
                    int op = in.readUnsignedByte();
                    String text = ControlHelper.readText(in);
                    if (op == ControlHelper.CLIP) main.post(() -> InputSources.copied(text));
                }
            } catch (IOException | RuntimeException e) {
                lost(app, this);
            }
        }

        private void send(Order order) {
            try {
                sender.execute(() -> {
                    try {
                        buffer.reset();
                        DataOutputStream d = new DataOutputStream(buffer);
                        order.write(d);
                        OutputStream out = stream.openOutputStream();
                        out.write(buffer.toByteArray());
                        out.flush();
                    } catch (IOException | RuntimeException e) {
                        lost(app, this);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException ignored) { /* closed */ }
        }

        private static void text(DataOutputStream out, int op, String text) throws IOException {
            byte[] b = text.getBytes(StandardCharsets.UTF_8);
            out.writeByte(op);
            out.writeInt(b.length);
            out.write(b);
        }

        void close() {
            sender.shutdown();
            try { stream.close(); } catch (IOException | RuntimeException ignored) {}
        }

        @Override public List<String> features() { return features; }

        @Override public void touch(int action, int pointer, float x, float y) {
            send(o -> { o.writeByte(ControlHelper.TOUCH); o.writeByte(action); o.writeInt(pointer); o.writeFloat(x); o.writeFloat(y); });
        }

        @Override public void scroll(float x, float y, float dx, float dy) {
            send(o -> { o.writeByte(ControlHelper.SCROLL); o.writeFloat(x); o.writeFloat(y); o.writeFloat(dx); o.writeFloat(dy); });
        }

        @Override public void text(String text) { send(o -> text(o, ControlHelper.TEXT, text)); }
        @Override public void key(String name) { send(o -> text(o, ControlHelper.KEY, name)); }
        @Override public void button(String name) { send(o -> text(o, ControlHelper.BUTTON, name)); }
        @Override public void release() { send(o -> o.writeByte(ControlHelper.RELEASE)); }
    }

    private static final class Timeouts {
        private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "HelperTimeout");
            t.setDaemon(true);
            return t;
        });
        static ScheduledFuture<?> after(long ms, Runnable r) { return timer.schedule(r, ms, TimeUnit.MILLISECONDS); }
    }
}
