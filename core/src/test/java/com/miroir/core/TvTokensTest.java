package com.miroir.core;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class TvTokensTest {

    private final TvTokens tokens = new TvTokens();

    @Test
    public void eachTvHasItsOwnForItsWholeSession() {
        String a = tokens.issue("cast/a"), b = tokens.issue("cast/b");
        assertNotEquals(a, b);
        // Loaded again after a screen turn: the same link still works
        assertEquals(a, tokens.issue("cast/a"));
        assertTrue(tokens.valid(a));
    }

    @Test
    public void aTvDoneTakesOnlyItsToken() {
        String a = tokens.issue("cast/a"), b = tokens.issue("dlna/b");
        tokens.revoke("cast/a");
        assertFalse(tokens.valid(a));
        assertTrue(tokens.valid(b));
        assertNotEquals(a, tokens.issue("cast/a"));
    }

    @Test
    public void unknownTokensAreRefused() {
        tokens.issue("cast/a");
        assertFalse(tokens.valid(null));
        assertFalse(tokens.valid(""));
        assertFalse(tokens.valid("0123"));
    }
}
