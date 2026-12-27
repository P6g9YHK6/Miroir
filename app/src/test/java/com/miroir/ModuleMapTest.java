package com.miroir;

import com.miroir.core.ModuleMap;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.fail;

/**
 * The README's picture of what each build is made of comes from its modules. After a module
 * changes: UPDATE_MODULE_MAP=1 ./gradlew testFullDebugUnitTest testLightDebugUnitTest
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ModuleMapTest {
    private static final File README = new File("../README.md");

    @Test
    public void readmeShowsTheModules() throws Exception {
        String flavor = BuildConfig.FLAVOR;
        String start = "<!-- modules:" + flavor + " -->\n", end = "<!-- /modules:" + flavor + " -->";
        String now = new ModuleMap(AppModules.create()).markdown();
        String readme = new String(Files.readAllBytes(README.toPath()), StandardCharsets.UTF_8);
        int i = readme.indexOf(start), j = readme.indexOf(end);
        if (i < 0 || j < i) fail("README.md has no " + start.trim() + " ... " + end + " block");
        String was = readme.substring(i + start.length(), j);
        if (was.equals(now)) return;
        if (System.getenv("UPDATE_MODULE_MAP") != null) {
            Files.write(README.toPath(), (readme.substring(0, i + start.length()) + now + readme.substring(j))
                .getBytes(StandardCharsets.UTF_8));
            return;
        }
        fail("README.md's module map for " + flavor + " is out of date. Run "
            + "UPDATE_MODULE_MAP=1 ./gradlew testFullDebugUnitTest testLightDebugUnitTest\n" + now);
    }
}
