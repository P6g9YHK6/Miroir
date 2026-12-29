package com.miroir.pluginhost;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** A plugin class built against an interface that has since gained a method. */
public class PluginsWholeTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void aClassMissingAnInterfaceMethodIsRefused() throws Exception {
        Path old = compile("old", null, "package c; public interface Api { String id(); }");
        Path plugin = compile("plugin", old, "package p; public final class Impl implements c.Api { public String id() { return \"p\"; } }");
        Path now = compile("now", null, "package c; public interface Api { String id(); int needs(); }");
        File pkg = jar(plugin, "p/Impl.class");

        Plugins.whole(pkg, loader(pkg, old));
        try {
            Plugins.whole(pkg, loader(pkg, now));
            fail("loaded a class without needs()");
        } catch (PluginException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("Impl has no needs()"));
        }
    }

    private ClassLoader loader(File pkg, Path api) throws Exception {
        ClassLoader core = new URLClassLoader(new URL[] {api.toUri().toURL()}, null);
        return new URLClassLoader(new URL[] {pkg.toURI().toURL()}, core);
    }

    private Path compile(String name, Path classpath, String source) throws Exception {
        Path src = tmp.newFolder(name + "-src").toPath(), out = tmp.newFolder(name).toPath();
        String cls = source.replaceAll("(?s).*(?:interface|class) (\\w+).*", "$1");
        Path file = src.resolve(cls + ".java");
        Files.write(file, source.getBytes(StandardCharsets.UTF_8));
        String[] args = classpath == null
            ? new String[] {"-d", out.toString(), file.toString()}
            : new String[] {"-cp", classpath.toString(), "-d", out.toString(), file.toString()};
        // javax.tools isn't in android.jar, but the tests run on a JDK
        Object javac = Class.forName("javax.tools.ToolProvider").getMethod("getSystemJavaCompiler").invoke(null);
        Object r = Class.forName("javax.tools.Tool").getMethod("run", java.io.InputStream.class, java.io.OutputStream.class, java.io.OutputStream.class, String[].class)
            .invoke(javac, null, null, null, args);
        assertEquals(0, r);
        return out;
    }

    private File jar(Path classes, String entry) throws Exception {
        File f = tmp.newFile("plugin.miroir");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            z.putNextEntry(new ZipEntry(entry));
            z.write(Files.readAllBytes(classes.resolve(entry)));
            z.closeEntry();
        }
        return f;
    }
}
