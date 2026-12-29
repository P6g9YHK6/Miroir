package com.miroir.plugintool;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.JdkClassFileProvider;
import com.android.tools.r8.OutputMode;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/** A "core" interface with a default method and a "module" implementing it, dexed for API 23. */
public class DexCheckTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void dexedWithCoreIsWhole() throws Exception {
        Path[] built = build();
        Path core = dex(built[0], null, "core"), module = dex(built[1], built[0], "module");
        assertEquals(List.of(), DexCheck.check(List.of(module), List.of(core)));
        // What release builds must not have: a class, one it refers to, or a string
        assertEquals(List.of("Lm/Mod; is in it", "Lc/Core; is in it"),
            DexCheck.check(List.of(module), List.of(core), List.of("Lm/Mod;", "Lc/Core;", "nowhere")));
    }

    @Test public void dexedWithoutCoreLacksTheDefault() throws Exception {
        Path[] built = build();
        Path core = dex(built[0], null, "core"), module = dex(built[1], null, "module");
        List<String> problems = DexCheck.check(List.of(module), List.of(core));
        assertEquals(problems.toString(), 1, problems.size());
        assertTrue(problems.get(0), problems.get(0).startsWith("m.Mod lacks c.Core.needs()"));
    }

    /** core's classes, then the module's */
    private Path[] build() throws Exception {
        Path src = tmp.newFolder("src").toPath(), core = tmp.newFolder("core").toPath(), module = tmp.newFolder("module").toPath();
        Path iface = write(src, "c/Core.java", "package c; public interface Core { String id(); default int needs() { return 0; } }");
        Path impl = write(src, "m/Mod.java", "package m; public final class Mod implements c.Core { public String id() { return \"m\"; } }");
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        assertEquals(0, javac.run(null, null, null, "--release", "11", "-d", core.toString(), iface.toString()));
        assertEquals(0, javac.run(null, null, null, "--release", "11", "-cp", core.toString(), "-d", module.toString(), impl.toString()));
        return new Path[] {core, module};
    }

    private Path dex(Path classes, Path classpath, String name) throws Exception {
        Path out = tmp.newFolder(name + "-dex").toPath();
        D8Command.Builder b = D8Command.builder().setMinApiLevel(23).setMode(CompilationMode.RELEASE)
            .addLibraryResourceProvider(JdkClassFileProvider.fromSystemJdk())
            .setOutput(out, OutputMode.DexIndexed);
        try (var walk = Files.walk(classes)) {
            walk.filter(p -> p.toString().endsWith(".class")).forEach(b::addProgramFiles);
        }
        if (classpath != null) b.addClasspathFiles(classpath);
        D8.run(b.build());
        return out.resolve("classes.dex");
    }

    private static Path write(Path dir, String name, String text) throws Exception {
        Path p = dir.resolve(name);
        Files.createDirectories(p.getParent());
        Files.write(p, text.getBytes(StandardCharsets.UTF_8));
        return p;
    }
}
