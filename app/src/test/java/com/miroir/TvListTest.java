package com.miroir;

import com.miroir.core.TvFinder.Tv;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;

/** One list over every TV target: a TV found twice is listed once, over the first target. */
public class TvListTest {
    private static String show(List<TvList.Item> items) {
        List<String> out = new ArrayList<>();
        for (TvList.Item i : items) out.add(i.tv.name + "/" + i.target);
        return String.join(", ", out);
    }

    @Test public void sameHostIsListedOnceOverTheFirstTarget() {
        List<Tv> cast = Arrays.asList(new Tv("Living room", "192.168.1.20", 8009));
        List<Tv> dlna = Arrays.asList(new Tv("Living room TV", "http://192.168.1.20:1497/desc.xml", 0),
            new Tv("Kodi", "http://192.168.1.37:1497/", 0));
        assertEquals("Kodi/1, Living room/0", show(TvList.merge(Arrays.asList(cast, dlna))));
    }

    @Test public void theFirstTargetWinsEvenWhenItsAnswerComesLater() {
        List<Tv> dlna = Arrays.asList(new Tv("Bedroom", "http://192.168.1.21:8060/dial.xml", 0));
        assertEquals("Bedroom/1", show(TvList.merge(Arrays.asList(Collections.<Tv>emptyList(), dlna))));
        List<Tv> cast = Arrays.asList(new Tv("Bedroom", "192.168.1.21", 8009));
        assertEquals("Bedroom/0", show(TvList.merge(Arrays.asList(cast, dlna))));
    }

    @Test public void orderIsByNameWhateverTheFindersSay() {
        List<Tv> a = Arrays.asList(new Tv("zeta", "10.0.0.3", 0), new Tv("Alpha", "10.0.0.1", 0));
        List<Tv> b = Arrays.asList(new Tv("beta", "http://10.0.0.2/", 0));
        String once = show(TvList.merge(Arrays.asList(a, b)));
        assertEquals("Alpha/0, beta/1, zeta/0", once);
        List<Tv> aReversed = new ArrayList<>(a);
        Collections.reverse(aReversed);
        assertEquals(once, show(TvList.merge(Arrays.asList(aReversed, b))));
    }

    @Test public void twoTvsOnOneHostOfTheSameTargetBothStay() {
        List<Tv> dlna = Arrays.asList(new Tv("Player A", "http://10.0.0.5:1000/a.xml", 0),
            new Tv("Player B", "http://10.0.0.5:2000/b.xml", 0));
        assertEquals("Player A/0, Player B/0", show(TvList.merge(Collections.singletonList(dlna))));
    }

    @Test public void hostOfAnAddressOrUrl() {
        assertEquals("192.168.1.20", TvList.hostOf("192.168.1.20"));
        assertEquals("192.168.1.20", TvList.hostOf("http://192.168.1.20:1497/desc.xml"));
        assertEquals("fe80::1", TvList.hostOf("http://[fe80::1]:80/"));
        assertEquals("tv.local", TvList.hostOf("http://TV.local/"));
    }
}
