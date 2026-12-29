package com.miroir.pluginhost;

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.bouncycastle.util.encoders.Base64;
import org.bouncycastle.util.encoders.Hex;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A plugin package (.miroir): a zip with plugin.json, classes.dex for the phone, and the same
 * classes as a jar for tests. A repository gives its SHA-256 and an Ed25519 signature of that digest.
 */
public final class PluginPackage {
    public static final String DEX = "classes.dex";
    private static final int MAX_MANIFEST = 64 * 1024;

    private PluginPackage() {}

    public static PluginManifest readManifest(File file) throws PluginException {
        try (ZipFile zip = new ZipFile(file)) {
            ZipEntry e = zip.getEntry(PluginManifest.FILE_NAME);
            if (e == null) throw new PluginException("No " + PluginManifest.FILE_NAME + " in the package");
            try (InputStream in = zip.getInputStream(e)) {
                return PluginManifest.parse(new String(read(in, MAX_MANIFEST), StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new PluginException("Can't read the package", e);
        }
    }

    public static boolean hasDex(File file) throws PluginException {
        try (ZipFile zip = new ZipFile(file)) {
            return zip.getEntry(DEX) != null;
        } catch (IOException e) {
            throw new PluginException("Can't read the package", e);
        }
    }

    public static byte[] sha256(File file) throws IOException {
        MessageDigest d;
        try {
            d = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] b = new byte[16 * 1024];
            for (int n; (n = in.read(b)) != -1; ) d.update(b, 0, n);
        }
        return d.digest();
    }

    /** The file is the one the repository signed: its digest matches, and {@code publicKey} signed that digest. */
    public static void verify(File file, String sha256Hex, String signature, String publicKey) throws PluginException {
        byte[] digest;
        try {
            digest = sha256(file);
        } catch (IOException e) {
            throw new PluginException("Can't read the package", e);
        }
        if (!Hex.toHexString(digest).equals(sha256Hex.toLowerCase(Locale.ROOT))) throw new PluginException("The package isn't the one listed");
        if (!signed(digest, signature, publicKey)) throw new PluginException("The package's signature is wrong");
    }

    public static boolean signed(byte[] message, String signature, String publicKey) {
        try {
            byte[] key = Base64.decode(publicKey), sig = Base64.decode(signature);
            if (key.length != Ed25519PublicKeyParameters.KEY_SIZE || sig.length != 64) return false;
            Ed25519Signer v = new Ed25519Signer();
            v.init(false, new Ed25519PublicKeyParameters(key, 0));
            v.update(message, 0, message.length);
            return v.verifySignature(sig);
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static boolean isPublicKey(String key) {
        try {
            return Base64.decode(key).length == Ed25519PublicKeyParameters.KEY_SIZE;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static byte[] read(InputStream in, long limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) != -1; ) {
            out.write(b, 0, n);
            if (out.size() > limit) throw new IOException("Too large");
        }
        return out.toByteArray();
    }
}
