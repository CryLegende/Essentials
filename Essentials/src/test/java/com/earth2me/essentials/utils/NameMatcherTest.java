package com.earth2me.essentials.utils;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

public class NameMatcherTest {
    private static final List<String> WARPS = Arrays.asList("1v1", "arene", "box", "box-ordinaire", "christmas", "cookie",
        "duel", "enchant", "henri", "jump", "spawn", "top", "tutoriel");

    @Test
    public void findsWhatPlayersMeant() {
        for (final String typed : Arrays.asList("chrismas", "christma", "christamas", "chrstmas", "chritsmas", "Christmas")) {
            assertEquals("christmas", NameMatcher.closest(typed, WARPS), typed);
        }
        assertEquals("cookie", NameMatcher.closest("cookies", WARPS));
        assertEquals("arene", NameMatcher.closest("arne", WARPS));
        assertEquals("arene", NameMatcher.closest("ar\u00e8ne", WARPS));
        assertEquals("tutoriel", NameMatcher.closest("tuto", WARPS));
        assertEquals("tutoriel", NameMatcher.closest("tutorial", WARPS));
        assertEquals("box-ordinaire", NameMatcher.closest("boxordinaire", WARPS));
        assertEquals("box", NameMatcher.closest("box", WARPS));
    }

    @Test
    public void neverGuesses() {
        for (final String typed : Arrays.asList("mine", "peche", "create", "to", "pvp", "", "\u00e9\u00e9", "1v2", "Notch")) {
            assertNull(NameMatcher.closest(typed, WARPS), typed);
        }
        assertNull(NameMatcher.closest("shopa", Arrays.asList("shopb", "shopc")));
        assertNull(NameMatcher.closest("shop", Arrays.asList("shopb", "shopc")));
        assertNull(NameMatcher.closest("arene", Collections.emptyList()));
    }
}
