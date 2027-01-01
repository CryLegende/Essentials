package com.earth2me.essentials.utils;

import java.text.Normalizer;
import java.util.Collection;
import java.util.Locale;

/**
 * Finds the name a player meant when they made a typing mistake.
 */
public final class NameMatcher {
    private static final int SHORTEST_PREFIX = 3;

    private NameMatcher() {
    }

    /**
     * Looks for the only name close enough to what was typed: same name without its accents and punctuation, then the
     * start of a name, then a name one or two letters away depending on its length.
     *
     * @return the name, or null if none is close enough or if several are as close as each other
     */
    public static String closest(final String typed, final Collection<String> names) {
        final String wanted = simplify(typed);
        if (wanted.isEmpty()) {
            return null;
        }

        String prefixed = null;
        int prefixedCount = 0;
        String nearest = null;
        int nearestDistance = Integer.MAX_VALUE;
        boolean tied = false;
        for (final String name : names) {
            final String candidate = simplify(name);
            if (candidate.equals(wanted)) {
                return name;
            }
            if (wanted.length() >= SHORTEST_PREFIX && candidate.startsWith(wanted)) {
                prefixed = name;
                prefixedCount++;
            }
            final int distance = distance(wanted, candidate);
            if (distance < nearestDistance) {
                nearest = name;
                nearestDistance = distance;
                tied = false;
            } else if (distance == nearestDistance) {
                tied = true;
            }
        }

        if (prefixedCount == 1) {
            return prefixed;
        }
        final int allowed = wanted.length() >= 7 ? 2 : wanted.length() >= 4 ? 1 : 0;
        return prefixedCount == 0 && !tied && nearestDistance <= allowed ? nearest : null;
    }

    static String simplify(final String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFD).toLowerCase(Locale.ENGLISH).replaceAll("[^a-z0-9]", "");
    }

    /**
     * Number of letters to add, remove, replace or swap with the next one to go from one word to the other.
     */
    static int distance(final String first, final String second) {
        int[] beforeLast = new int[second.length() + 1];
        int[] last = new int[second.length() + 1];
        int[] current = new int[second.length() + 1];
        for (int j = 0; j <= second.length(); j++) {
            last[j] = j;
        }
        for (int i = 1; i <= first.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= second.length(); j++) {
                final int replaced = last[j - 1] + (first.charAt(i - 1) == second.charAt(j - 1) ? 0 : 1);
                current[j] = Math.min(replaced, Math.min(last[j], current[j - 1]) + 1);
                if (i > 1 && j > 1 && first.charAt(i - 1) == second.charAt(j - 2) && first.charAt(i - 2) == second.charAt(j - 1)) {
                    current[j] = Math.min(current[j], beforeLast[j - 2] + 1);
                }
            }
            final int[] free = beforeLast;
            beforeLast = last;
            last = current;
            current = free;
        }
        return last[second.length()];
    }
}
