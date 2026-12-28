package com.miroir.control;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AccessibilityInputTest {

    private static void edit(String expected, int cursor, String old, int from, int to, String insert, int delete) {
        AccessibilityInput.Edit e = AccessibilityInput.Edit.of(old, from, to, insert, delete);
        assertEquals(expected, e.text);
        assertEquals(cursor, e.cursor);
    }

    @Test
    public void textGoesToTheCursorOrReplacesTheSelection() {
        edit("abXcd", 3, "abcd", 2, 2, "X", 0);
        edit("aXd", 2, "abcd", 3, 1, "X", 0);
        edit("abcdX", 5, "abcd", -1, -1, "X", 0);
        edit("abcdX", 5, "abcd", 2, 99, "X", 0);
    }

    @Test
    public void backspaceDeletesASelectionOrOneWholeCharacter() {
        edit("acd", 1, "abcd", 2, 2, "", 1);
        edit("ad", 1, "abcd", 1, 3, "", 1);
        edit("", 0, "", 0, 0, "", 1);
        edit("a", 1, "a\ud83d\ude00", 3, 3, "", 1);
    }

    @Test
    public void wheelSwipesStayAwayFromTheEdges() {
        for (float at : new float[]{0, 0.5f, 1}) {
            for (float by : new float[]{-0.35f, 0, 0.35f}) {
                float start = AccessibilityInput.inside(at, by);
                assertEquals(0.5f, start, 0.4001f);
                assertEquals(0.5f, start + by, 0.4001f);
            }
        }
    }
}
