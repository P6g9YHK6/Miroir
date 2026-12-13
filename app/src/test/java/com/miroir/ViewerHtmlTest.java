package com.miroir;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ViewerHtmlTest {

    private MiroirService service;

    @Before
    public void setUp() {
        // Attached to a context (for assets) without starting anything
        service = Robolectric.buildService(MiroirService.class).get();
    }

    @Test
    public void templateIsFullyFilledIn() throws Exception {
        String html = service.buildViewerHtml("123456", null);
        assertTrue(html.startsWith("<!DOCTYPE html>"));
        assertTrue(html.contains("var PIN='123456';"));
        assertTrue(html.contains("<html lang=\"en\">"));
        assertTrue(html.contains("\"live\":\"Live\""));
        assertFalse(html.contains("{{"));
    }

    @Test
    public void pinIsEscapedForJs() throws Exception {
        String html = service.buildViewerHtml("a'b\\c", null);
        assertTrue(html.contains("var PIN='a\\'b\\\\c';"));
    }

    @Test
    public void languageTagsMatchSupportedOnes() {
        assertEquals("fr", ViewerPage.matchLanguage("fr-CH"));
        assertEquals("pt-BR", ViewerPage.matchLanguage("pt-PT"));
        assertEquals("pt-BR", ViewerPage.matchLanguage("pt_br"));
        assertEquals("zh-CN", ViewerPage.matchLanguage("zh-Hans-CN"));
        assertEquals(null, ViewerPage.matchLanguage("sv-SE"));
        assertEquals(null, ViewerPage.matchLanguage(""));
        assertEquals(null, ViewerPage.matchLanguage(null));
    }

    @Test
    public void choiceComesFromAddressThenCookie() {
        java.util.Map<String, String> headers = new java.util.HashMap<>();
        headers.put("cookie", "a=1; miroir_lang=ja; b=2");
        assertEquals("ja", MiroirService.languageChoice("pin=1", headers));
        assertEquals("ko", MiroirService.languageChoice("pin=1&lang=ko", headers));
        assertEquals(null, MiroirService.languageChoice("", new java.util.HashMap<>()));
    }

    @Test
    public void stringsCantCloseTheScript() {
        assertEquals("\"\\u003c/script>\\\"x\\\"\"", ViewerPage.jsonString("</script>\"x\""));
    }
}
