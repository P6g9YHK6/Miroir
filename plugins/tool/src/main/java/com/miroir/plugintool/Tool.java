package com.miroir.plugintool;

import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.OutputMode;

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Builds Miroir plugin packages (.miroir) and repositories.
 *
 * <pre>
 * genkey KEY                                     a new Ed25519 key: keep it secret, never commit it
 * pack CLASSES PLUGIN_JSON ANDROID_JARS MIN_API OUT [CLASSPATH... | +BUNDLED_JAR...]
 * repo KEY OUT_DIR NAME PPP...                   copies the packages, writes a signed index.json
 * checkdex APK_OR_PPP... [--context FILE...] [--absent STRING...]
 *                                                fails on classes missing core's default methods,
 *                                                or with any of those strings (Lclass; for a class)
 * </pre>
 *
 * A package is a zip with plugin.json, classes.dex for the phone and the same classes as a jar
 * for tests on a computer. A repository entry signs the package's SHA-256 with Ed25519.
 */
public final class Tool {
    /** Zip entries all get this time, so the same classes make the same package */
    private static final long TIME = 315532800000L + 86_400_000L;

    private Tool() {}

    public static void main(String[] a) throws Exception {
        switch (a.length > 0 ? a[0] : "") {
            case "genkey": genKey(Paths.get(a[1])); break;
            case "pack": {
                List<Path> cp = new ArrayList<>(), bundled = new ArrayList<>();
                for (int i = 6; i < a.length; i++) {
                    if (a[i].startsWith("+")) bundled.add(Paths.get(a[i].substring(1))); else cp.add(Paths.get(a[i]));
                }
                pack(Paths.get(a[1]), Paths.get(a[2]), a[3], Integer.parseInt(a[4]), Paths.get(a[5]), cp, bundled);
                break;
            }
            case "repo": {
                List<Path> packages = new ArrayList<>();
                for (int i = 4; i < a.length; i++) packages.add(Paths.get(a[i]));
                repo(Paths.get(a[1]), Paths.get(a[2]), a[3], packages);
                break;
            }
            case "checkdex": {
                List<Path> targets = new ArrayList<>(), context = new ArrayList<>();
                List<String> absent = new ArrayList<>();
                List<Path> to = targets;
                for (int i = 1; i < a.length; i++) {
                    if (a[i].equals("--context")) to = context;
                    else if (a[i].equals("--absent")) to = null;
                    else if (to == null) absent.add(a[i]);
                    else to.add(Paths.get(a[i]));
                }
                List<String> problems = DexCheck.check(targets, context, absent);
                if (!problems.isEmpty()) {
                    for (String p : problems) System.err.println(p);
                    System.exit(1);
                }
                break;
            }
            default:
                System.err.println("genkey KEY | pack CLASSES PLUGIN_JSON ANDROID_JARS MIN_API OUT [CP... | +JAR...] | repo KEY OUT_DIR NAME PPP... | checkdex FILE... [--context FILE...] [--absent STRING...]");
                System.exit(2);
        }
    }

    static void genKey(Path key) throws IOException {
        if (Files.exists(key)) throw new IOException(key + " exists: a new key would orphan every plugin signed with it");
        Ed25519PrivateKeyParameters k = new Ed25519PrivateKeyParameters(new SecureRandom());
        Files.write(key, (Base64.getEncoder().encodeToString(k.getEncoded()) + "\n").getBytes(StandardCharsets.US_ASCII));
        System.out.println("Public key: " + publicKey(k));
    }

    /** What the app has for every module and plugin: never in a package. */
    static final String[] PROVIDED = {"com/miroir/core/", "androidx/", "kotlin/", "android/support/", "org/bouncycastle/crypto/",
        "org/bouncycastle/jce/", "org/bouncycastle/jcajce/", "org/bouncycastle/math/", "org/bouncycastle/util/", "org/bouncycastle/asn1/"};

    static void pack(Path classes, Path manifest, String androidJars, int minApi, Path out, List<Path> classpath,
                     List<Path> bundled) throws Exception {
        Map<String, byte[]> files = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(classes)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                if (Files.isRegularFile(p) && p.toString().endsWith(".class")) {
                    files.put(classes.relativize(p).toString().replace('\\', '/'), Files.readAllBytes(p));
                }
            }
        }
        if (files.isEmpty()) throw new IOException("No classes in " + classes);
        // Libraries the app doesn't have go in with the plugin's own classes
        for (Path jar : bundled) {
            try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(Files.newInputStream(jar))) {
                for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    String n = e.getName();
                    if (e.isDirectory() || !n.endsWith(".class") || n.startsWith("META-INF/")) continue;
                    for (String p : PROVIDED) {
                        if (n.startsWith(p)) throw new IOException(jar.getFileName() + " has " + n + ": the app has it, so make it compileOnly");
                    }
                    if (files.put(n, readAll(z)) != null) throw new IOException(n + " is in two places");
                }
            }
        }
        Json.Obj m = Json.parse(new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8));
        String entry = m.str("entryClass");
        if (!files.containsKey(entry.replace('.', '/') + ".class")) throw new IOException("entryClass " + entry + " isn't in the classes");

        Path tmp = Files.createTempDirectory("miroir");
        try {
            Path jar = tmp.resolve("classes.jar");
            try (OutputStream o = Files.newOutputStream(jar)) { zip(o, files); }
            Path dexDir = Files.createDirectory(tmp.resolve("dex"));
            D8Command.Builder b = D8Command.builder()
                .addProgramFiles(jar)
                .setMinApiLevel(minApi)
                .setMode(CompilationMode.RELEASE)
                .setOutput(dexDir, OutputMode.DexIndexed);
            for (String lib : androidJars.split(java.io.File.pathSeparator)) b.addLibraryFiles(Paths.get(lib));
            // Without core, D8 can't give the plugin's classes core's default methods (minSdk 23)
            Path core = null;
            for (Path p : classpath) {
                if (!Files.exists(p)) continue;
                b.addClasspathFiles(p);
                if (core == null && has(p, "com/miroir/core/Module.class")) core = p;
            }
            if (core == null) throw new IOException("core isn't on the classpath");
            D8.run(b.build());
            Path dex = dexDir.resolve("classes.dex");
            if (!Files.exists(dex)) throw new IOException("D8 made no classes.dex");
            // And the result checked against core dexed the way the app dexes it
            Path coreDex = Files.createDirectory(tmp.resolve("core"));
            D8Command.Builder cb = D8Command.builder().addProgramFiles(core).setMinApiLevel(minApi)
                .setMode(CompilationMode.RELEASE).setOutput(coreDex, OutputMode.DexIndexed);
            for (String lib : androidJars.split(java.io.File.pathSeparator)) cb.addLibraryFiles(Paths.get(lib));
            for (Path p : classpath) if (Files.exists(p) && !p.equals(core)) cb.addClasspathFiles(p);
            D8.run(cb.build());
            List<String> problems = DexCheck.check(List.of(dex), List.of(coreDex.resolve("classes.dex")));
            if (!problems.isEmpty()) throw new IOException(String.join("\n", problems));
            Map<String, byte[]> all = new TreeMap<>(files);
            all.put("classes.dex", Files.readAllBytes(dex));
            all.put("plugin.json", Files.readAllBytes(manifest));
            Files.createDirectories(out.toAbsolutePath().getParent());
            try (OutputStream o = Files.newOutputStream(out)) { zip(o, all); }
        } finally {
            try (Stream<Path> walk = Files.walk(tmp)) {
                walk.sorted((x, y) -> y.compareTo(x)).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static boolean has(Path p, String entry) throws IOException {
        if (Files.isDirectory(p)) return Files.exists(p.resolve(entry));
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(p.toFile())) {
            return z.getEntry(entry) != null;
        }
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
        return o.toByteArray();
    }

    static void repo(Path keyFile, Path outDir, String name, List<Path> packages) throws Exception {
        Ed25519PrivateKeyParameters key = readKey(keyFile);
        Files.createDirectories(outDir);
        StringBuilder s = new StringBuilder("{\n  \"formatVersion\": 1,\n  \"name\": ").append(Json.quote(name)).append(",\n  \"plugins\": [");
        boolean first = true;
        for (Path pkg : packages) {
            Json.Obj m = Json.parse(readEntry(pkg, "plugin.json"));
            String file = m.str("pluginId") + "-" + m.num("versionCode") + ".miroir";
            byte[] bytes = Files.readAllBytes(pkg);
            Files.write(outDir.resolve(file), bytes);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            s.append(first ? "\n" : ",\n").append("    {");
            first = false;
            for (String f : new String[]{"pluginId", "name", "versionName", "apiVersion", "author", "description"}) {
                if (m.has(f)) s.append(Json.quote(f)).append(": ").append(Json.quote(m.str(f))).append(", ");
            }
            s.append("\"versionCode\": ").append(m.num("versionCode"))
                .append(", \"package\": ").append(Json.quote(file))
                .append(", \"sha256\": ").append(Json.quote(hex(digest)))
                .append(", \"signature\": ").append(Json.quote(Base64.getEncoder().encodeToString(sign(key, digest))))
                .append(", \"publicKey\": ").append(Json.quote(publicKey(key)))
                .append("}");
        }
        s.append("\n  ],\n  \"revoked\": []\n}\n");
        Files.write(outDir.resolve("index.json"), s.toString().getBytes(StandardCharsets.UTF_8));
    }

    static Ed25519PrivateKeyParameters readKey(Path keyFile) throws IOException {
        byte[] seed = Base64.getDecoder().decode(new String(Files.readAllBytes(keyFile), StandardCharsets.US_ASCII).trim());
        return new Ed25519PrivateKeyParameters(seed, 0);
    }

    static String publicKey(Ed25519PrivateKeyParameters k) {
        return Base64.getEncoder().encodeToString(k.generatePublicKey().getEncoded());
    }

    static byte[] sign(Ed25519PrivateKeyParameters k, byte[] message) {
        Ed25519Signer s = new Ed25519Signer();
        s.init(true, k);
        s.update(message, 0, message.length);
        return s.generateSignature();
    }

    private static void zip(OutputStream o, Map<String, byte[]> files) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(o)) {
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                ZipEntry entry = new ZipEntry(e.getKey());
                entry.setTime(TIME);
                z.putNextEntry(entry);
                z.write(e.getValue());
                z.closeEntry();
            }
        }
    }

    private static String readEntry(Path zip, String name) throws IOException {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(zip.toFile())) {
            ZipEntry e = z.getEntry(name);
            if (e == null) throw new IOException(zip + " has no " + name);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            z.getInputStream(e).transferTo(out);
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }
}
