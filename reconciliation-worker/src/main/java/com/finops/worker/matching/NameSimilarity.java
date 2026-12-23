package com.finops.worker.matching;

import org.apache.commons.text.similarity.JaroWinklerSimilarity;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Compares company and person names as they appear in bank statements: shortened, with legal
 * forms, card numbers and booking texts around them.
 */
final class NameSimilarity {

    private static final Set<String> NOISE = Set.of(
            // legal forms
            "gmbh", "ag", "kg", "ltd", "limited", "llc", "inc", "corp", "corporation", "co", "company", "plc",
            "sa", "sarl", "sas", "srl", "spa", "bv", "nv", "ltda", "pty", "the", "and",
            // booking texts
            "payment", "transfer", "sepa", "card", "purchase", "pos", "invoice", "ref", "from", "to", "wire",
            "virement", "vir", "prlv", "pix");

    private static final JaroWinklerSimilarity JARO_WINKLER = new JaroWinklerSimilarity();

    private NameSimilarity() {
    }

    /** @return the name in the form that {@link #of} expects; empty if nothing usable is left */
    static String normalize(String name) {
        if (name == null) {
            return "";
        }
        String ascii = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        List<String> tokens = Arrays.stream(ascii.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
                .filter(token -> token.length() > 1 && !NOISE.contains(token) && !token.matches("\\d+"))
                .toList();
        String result = String.join(" ", tokens);
        return result.length() < 3 ? "" : result;
    }

    /**
     * @return 0 to 1. The words of the shorter name are each compared with the best fitting word of
     * the longer one, so extra words and another order do not matter.
     */
    static double of(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        if (a.equals(b)) {
            return 1;
        }
        String[] first = a.split(" ");
        String[] second = b.split(" ");
        boolean firstIsShorter = first.length < second.length
                || first.length == second.length && a.compareTo(b) < 0;
        return Math.max(JARO_WINKLER.apply(a, b),
                firstIsShorter ? wordSimilarity(first, second) : wordSimilarity(second, first));
    }

    private static double wordSimilarity(String[] shorter, String[] longer) {
        double sum = 0;
        int length = 0;
        for (String word : shorter) {
            double best = 0;
            for (String other : longer) {
                best = Math.max(best, JARO_WINKLER.apply(word, other));
            }
            sum += best * word.length();
            length += word.length();
        }
        return sum / length;
    }
}
