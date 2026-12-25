package com.finops.worker.matching;

import org.apache.commons.text.similarity.JaroWinklerSimilarity;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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

    /** "u.s.a.", "s&b", "k+s", "j p morgan": letters that stand alone belong together. */
    private static final Pattern SINGLE_LETTERS = Pattern.compile("(?<![\\p{L}\\p{N}'’])\\p{L}(?:[.&+\\s]{1,3}\\p{L}(?![\\p{L}\\p{N}]))+");
    /** Words with less weight than this do not identify anybody. In 1,000 names: words that more than 30 of them have. */
    private static final double COMMON = 0.5;

    private static final JaroWinklerSimilarity JARO_WINKLER = new JaroWinklerSimilarity();

    private NameSimilarity() {
    }

    /**
     * @return the name in the form that {@link #of} expects. Empty if it is unknown who it is: only booking texts, legal
     * forms and numbers. An empty name fits everybody, so "3M", "HP" and "X Corp" must not become one
     */
    static String normalize(String name) {
        if (name == null) {
            return "";
        }
        String ascii = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        String joined = SINGLE_LETTERS.matcher(ascii).replaceAll(letters -> letters.group().replaceAll("[^\\p{L}]", ""));
        List<String> tokens = Arrays.stream(joined.split("[^\\p{L}\\p{N}]+"))
                .filter(token -> !token.isEmpty() && !NOISE.contains(token) && !token.matches("\\d+")).toList();
        List<String> words = tokens.stream().filter(token -> token.length() > 1).toList();
        return String.join(" ", words.isEmpty() ? tokens : words);
    }

    /** All words count the same. */
    static double of(String a, String b) {
        return of(a, b, Map.of());
    }

    /**
     * The words of the shorter name are each compared with the best fitting word of the longer one, so extra words and
     * another order do not matter. A word counts less the more names have it: that two names share "services" says little
     * if every third company has that word.
     *
     * @param weights see {@link #weights}. Words that are not in it count fully
     * @return 0 to 1
     */
    static double of(String a, String b, Map<String, Double> weights) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        if (a.equals(b)) {
            return 1;
        }
        if (a.length() < 3 || b.length() < 3) {
            // "HP" and "HPE" differ in one letter and are two companies. "HP Germany" has the whole name in it
            String shorter = a.length() < b.length() ? a : b;
            String longer = a.length() < b.length() ? b : a;
            return Arrays.asList(longer.split(" ")).contains(shorter)
                    ? Math.min(1, weights.getOrDefault(shorter, 1.0) / COMMON) : 0;
        }
        String[] first = a.split(" ");
        String[] second = b.split(" ");
        boolean firstIsShorter = first.length < second.length
                || first.length == second.length && a.compareTo(b) < 0;
        String rareA = rareWords(first, weights);
        String rareB = rareWords(second, weights);
        double whole = rareA.isEmpty() || rareB.isEmpty() ? 0 : JARO_WINKLER.apply(rareA, rareB);
        return Math.max(whole, firstIsShorter ? wordSimilarity(first, second, weights) : wordSimilarity(second, first, weights));
    }

    /**
     * @param names normalized, each different name once
     * @return for each word 0 (all names have it) to 1 (only one has it)
     */
    static Map<String, Double> weights(Set<String> names) {
        Map<String, Integer> count = new HashMap<>();
        names.forEach(name -> Arrays.stream(name.split(" ")).distinct().forEach(word -> count.merge(word, 1, Integer::sum)));
        double all = Math.log(names.size() + 1.0);
        Map<String, Double> result = new HashMap<>();
        count.forEach((word, number) -> result.put(word, 1 - Math.log(number) / all));
        return result;
    }

    private static String rareWords(String[] words, Map<String, Double> weights) {
        return Arrays.stream(words).filter(word -> weights.getOrDefault(word, 1.0) >= COMMON).collect(Collectors.joining(" "));
    }

    private static double wordSimilarity(String[] shorter, String[] longer, Map<String, Double> weights) {
        double sum = 0;
        double possible = 0;
        double evidence = 0;
        for (String word : shorter) {
            double best = 0;
            for (String other : longer) {
                best = Math.max(best, JARO_WINKLER.apply(word, other));
            }
            double weight = weights.getOrDefault(word, 1.0);
            sum += best * weight * word.length();
            possible += weight * word.length();
            evidence = Math.max(evidence, best * weight);
        }
        // If only common words are left to compare, even all of them prove nothing
        return possible == 0 ? 0 : sum / possible * Math.min(1, evidence / COMMON);
    }
}
