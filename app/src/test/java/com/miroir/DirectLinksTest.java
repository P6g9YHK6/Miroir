package com.miroir;

import com.miroir.core.Modules;
import com.miroir.links.LinksTarget;

import org.junit.Before;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** Browsers covers the viewer page and its own requests; Direct links, apps opening an address. */
public class DirectLinksTest {
    private static final String NO_BROWSERS = "Browsers are turned off on this device";
    private static final String NO_LINKS = "Direct links are turned off on this device";

    /** Once per process: a no-op when another test installed the app's list, which has it too. */
    @Before
    public void withLinks() { Modules.install(Collections.singletonList(new LinksTarget(0))); }

    @Test
    public void appsGoByDirectLinks() {
        assertNull(MiroirService.refusal("/stream", "", false, true));
        assertNull(MiroirService.refusal("/snapshot.jpg", "pin=1234", false, true));
        assertEquals(NO_LINKS, MiroirService.refusal("/live.mp4", "", true, false));
        assertEquals(NO_LINKS, MiroirService.refusal("/audio", "pin=1234", true, false));
    }

    @Test
    public void thePageGoesByBrowsers() {
        assertNull(MiroirService.refusal("/stream", "t=1&from=page", true, false));
        assertNull(MiroirService.refusal("/audio", "from=page&pin=1234", true, false));
        assertEquals(NO_BROWSERS, MiroirService.refusal("/video.mp4", "t=1&from=page", false, true));
        assertEquals(NO_BROWSERS, MiroirService.refusal("/", "", false, true));
    }

    @Test
    public void thePageOwnStreamsStayWithBrowsers() {
        assertEquals(NO_BROWSERS, MiroirService.refusal("/video.h264", "", false, true));
        assertEquals(NO_BROWSERS, MiroirService.refusal("/audio.webm", "", false, true));
        assertNull(MiroirService.refusal("/audio.webm", "", true, false));
    }
}
