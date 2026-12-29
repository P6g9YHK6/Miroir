package com.miroir;

import android.content.Context;

import org.robolectric.RuntimeEnvironment;

import com.miroir.core.Format;
import com.miroir.core.Module;
import com.miroir.core.ModuleMap;
import com.miroir.core.Part;
import com.miroir.core.Target;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/**
 * The map of each build (site/modules.svg, site/modules-light.svg; the README and the site show
 * it) is drawn from what its parts declare. After a change:
 * UPDATE_MODULE_MAP=1 ./gradlew testFullDebugUnitTest testLightDebugUnitTest
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ModuleMapTest {
    @Test
    public void siteShowsTheBuild() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        boolean light = BuildConfig.LIGHT;
        // Every box comes from a module: the build's own list
        List<Part> parts = new ArrayList<>();
        for (Module m : AppModules.create()) {
            Part p = Part.of(m, m instanceof Target ? c.getString(((Target) m).title()) : null);
            if (p != null) parts.add(p);
        }
        String name = light ? "Miroir Light" : "Miroir";
        String now = new ModuleMap(parts, path -> Light.route(c, path)).svg("What " + name + " is built from");
        File file = new File(light ? "../site/modules-light.svg" : "../site/modules.svg");
        String was = file.exists() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
        if (was.equals(now)) return;
        if (System.getenv("UPDATE_MODULE_MAP") != null) {
            Files.write(file.toPath(), now.getBytes(StandardCharsets.UTF_8));
            return;
        }
        fail(file + " no longer matches what " + name + " is built from. Run "
            + "UPDATE_MODULE_MAP=1 ./gradlew testFullDebugUnitTest testLightDebugUnitTest");
    }

    /** Auto quality follows the formats that declare it: exactly those that measure their viewers. */
    @Test
    public void aFormatReportsPaceExactlyWhenItMeasuresIt() throws Exception {
        for (Module m : AppModules.create()) {
            if (m instanceof Format) {
                boolean measures = m.getClass().getMethod("worstDelivered").getDeclaringClass() != Format.class;
                assertEquals(m.id(), measures, ((Format) m).reportsPace());
            } else if (m instanceof com.miroir.core.Rtp) {
                boolean measures = m.getClass().getMethod("worstDelivered").getDeclaringClass() != com.miroir.core.Rtp.class;
                assertEquals(m.id(), measures, ((com.miroir.core.Rtp) m).reportsPace());
            }
        }
    }
}
