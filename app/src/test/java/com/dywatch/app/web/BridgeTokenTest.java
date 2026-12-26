package com.dywatch.app.web;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class BridgeTokenTest {

    @Test
    public void generatedTokensAreHexAndUnique() {
        String a = BridgeToken.generate();
        String b = BridgeToken.generate();
        assertEquals(32, a.length());
        assertEquals(32, b.length());
        assertTrue(a.matches("[0-9a-f]{32}"));
        assertNotEquals(a, b);
    }

    @Test
    public void matchesRequiresExactNonEmptyToken() {
        String tok = BridgeToken.generate();
        assertTrue(BridgeToken.matches(tok, tok));
        assertFalse(BridgeToken.matches(tok, tok.toUpperCase()));
        assertFalse(BridgeToken.matches(tok, tok + "0"));
        assertFalse(BridgeToken.matches(tok, ""));
        assertFalse(BridgeToken.matches(tok, null));
        assertFalse(BridgeToken.matches("", ""));
        assertFalse(BridgeToken.matches(null, null));
    }
}
