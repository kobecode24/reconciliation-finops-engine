package com.finops.worker.matching;

import org.apache.commons.text.similarity.JaroWinklerSimilarity;

import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Finds the ledger items that could belong to an open bank item, for a person or a model to choose
 * from. Whatever can be calculated is decided here: the difference in the amount must be possible
 * as a fee or a discount, and the payment must not name another invoice.
 */
public final class Candidates {

    /** Fees are a few dozen in any currency. Discounts are a few percent, and the payment mentions them. */
    static final BigDecimal MAX_FEE = new BigDecimal("50");
    static final BigDecimal MAX_DISCOUNT = new BigDecimal("0.05");
    static final int MAX_DAYS = 90;

    private static final Pattern DISCOUNT = Pattern.compile("skonto|discount|escompte|descuento|desconto|rabatt|remise",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern REFERENCE = Pattern.compile("\\b([A-Za-z]{2,5})[-/ ]?(\\d{4,})\\b");
    /** More different than one missing or two swapped digits: another invoice. */
    private static final double SAME_NUMBER = 0.9;

    /** From here on a model does not have to confirm that two names are the same. Stricter than the rules: they also compare the amount. */
    private static final double SAME_NAME = 0.95;
    /** How similar a name and its initials are, compared with 1 for the same name. */
    private static final double INITIALS = 0.9;
    private static final Set<String> SMALL_WORDS = Set.of("of", "and", "the", "for", "in", "und", "fuer", "de", "des", "du", "et", "da", "do", "dos", "das", "e", "y");

    /** With fewer different names, nobody can say which words are common. */
    private static final int MIN_NAMES = 6;
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Pattern NUMBER = Pattern.compile("\\d{4,}");
    private static final JaroWinklerSimilarity JARO_WINKLER = new JaroWinklerSimilarity();

    private Candidates() {
    }

    /**
     * @param partners ledger names that earlier decisions connect with the name of the bank item
     * @return at most {@code count} items, the most similar first
     */
    public static List<Item> closest(Item bank, Collection<Item> ledger, Collection<String> partners, int count) {
        String name = NameSimilarity.normalize(bank.name());
        String text = NameSimilarity.normalize(bank.description());
        List<String> numbers = numbers(bank);
        List<Item> possible = ledger.stream().filter(item -> possible(bank, item)).toList();
        Map<String, Double> weights = NameSimilarity.weights(names(possible));
        Set<String> initials = initials(possible);
        return possible.stream()
                .map(item -> new Rated(item, rate(bank, name, text, numbers, item, partners, weights, initials)))
                .sorted(Comparator.comparingDouble(Rated::rating).reversed()
                        .thenComparing(rated -> rated.item().date()).thenComparing(rated -> rated.item().id()))
                .limit(count).map(Rated::item).toList();
    }

    /**
     * The names say it without a model: they are similar in the words that make them special, or one has the initials of
     * the other.
     *
     * @param candidates all that could be chosen. What many of them have in common does not count
     */
    public static boolean sameName(String name, Item candidate, Collection<Item> candidates) {
        return NameSimilarity.of(NameSimilarity.normalize(name), NameSimilarity.normalize(candidate.name()),
                NameSimilarity.weights(names(candidates))) >= SAME_NAME || sameInitials(name, candidate.name(), initials(candidates));
    }

    /**
     * Leaves out the words that at least half of the candidates have. They say nothing about who it is, but models take
     * them for a similarity.
     *
     * @return the name itself if nothing else would be left, or if there are too few candidates to tell
     */
    public static String withoutCommonWords(String name, Collection<Item> candidates) {
        Set<String> names = names(candidates);
        if (name == null || names.size() < MIN_NAMES) {
            return name;
        }
        Map<String, Long> count = names.stream().flatMap(other -> Arrays.stream(other.split(" ")).distinct())
                .collect(Collectors.groupingBy(word -> word, Collectors.counting()));
        Predicate<String> common = word -> word.length() > 2 && 2 * count.getOrDefault(word, 0L) >= names.size();
        if (Arrays.stream(NameSimilarity.normalize(name).split(" ")).allMatch(common)) {
            return name;
        }
        String rest = WORD.matcher(name).replaceAll(word -> common.test(NameSimilarity.normalize(word.group())) ? ""
                : Matcher.quoteReplacement(word.group()));
        return rest.replaceAll("\\([^\\p{L}\\p{N}]*\\)", "").replaceAll("\\s+", " ").replaceAll(" (?=[,.;)])", "")
                .replaceAll("^[ ,;/&'-]+|[ ,;/&'-]+$", "");
    }

    private static Set<String> names(Collection<Item> items) {
        return items.stream().map(item -> NameSimilarity.normalize(item.name())).filter(name -> !name.isEmpty())
                .collect(Collectors.toSet());
    }

    static boolean possible(Item bank, Item ledger) {
        return bank.currency().equals(ledger.currency())
                && bank.amount().signum() == ledger.amount().signum()
                && Math.abs(ChronoUnit.DAYS.between(bank.date(), ledger.date())) <= MAX_DAYS
                && differenceIsPossible(bank, ledger) && !namesAnotherInvoice(bank, ledger);
    }

    private static boolean differenceIsPossible(Item bank, Item ledger) {
        BigDecimal less = ledger.amount().abs().subtract(bank.amount().abs());
        return less.abs().compareTo(MAX_FEE) <= 0 && less.abs().compareTo(bank.amount().abs()) < 0
                || less.signum() > 0 && less.compareTo(ledger.amount().abs().multiply(MAX_DISCOUNT)) <= 0
                && bank.description() != null && DISCOUNT.matcher(bank.description()).find();
    }

    /** The payment says "INV-20931" and the candidate is INV-20544. */
    private static boolean namesAnotherInvoice(Item bank, Item ledger) {
        var reference = REFERENCE.matcher(String.valueOf(ledger.reference()));
        if (!reference.find()) {
            return false;
        }
        List<String> sameKind = REFERENCE.matcher(bank.reference() + " " + bank.description()).results()
                .filter(number -> number.group(1).equalsIgnoreCase(reference.group(1))).map(number -> number.group(2)).toList();
        return !sameKind.isEmpty()
                && sameKind.stream().noneMatch(number -> JARO_WINKLER.apply(number, reference.group(2)) >= SAME_NUMBER);
    }

    private record Rated(Item item, double rating) {
    }

    private static double rate(Item bank, String name, String text, List<String> numbers, Item item,
                               Collection<String> partners, Map<String, Double> weights, Set<String> initials) {
        String other = NameSimilarity.normalize(item.name());
        double party = partners.contains(item.name()) ? 1
                : Math.max(Math.max(NameSimilarity.of(name, other, weights), NameSimilarity.of(text, other, weights)),
                        sameInitials(bank.name(), item.name(), initials) ? INITIALS : 0);
        double reference = numbers.stream()
                .flatMap(a -> numbers(item).stream().map(b -> (double) JARO_WINKLER.apply(a, b)))
                .max(Double::compare).orElse(0.0);
        double amount = 1 - bank.amount().subtract(item.amount()).abs().doubleValue()
                / MAX_FEE.max(item.amount().abs().multiply(MAX_DISCOUNT)).doubleValue();
        double days = 1 - Math.abs(ChronoUnit.DAYS.between(bank.date(), item.date())) / (double) MAX_DAYS;
        // Weak similarities are noise: any two names share a few letters
        return 2 * Math.max(0, party - 0.6) / 0.4 + 2 * Math.max(0, reference - 0.8) / 0.2
                + (bank.amount().compareTo(item.amount()) == 0 ? 1 : 0.6 * amount) + 0.3 * days;
    }

    /** "IBEW" is International Brotherhood of Electrical Workers. Letters that many others have as well, as a word or as initials, say nothing. */
    private static boolean sameInitials(String a, String b, Set<String> others) {
        return sameInitials(a, b, others, String::contains);
    }

    private static boolean sameInitials(String a, String b, Set<String> others, BiPredicate<String, String> has) {
        return hasInitials(a, initials(b), others, has) || hasInitials(b, initials(a), others, has) || abbreviates(a, b) || abbreviates(b, a);
    }

    /**
     * "Embratel" is Empresa Brasileira de Telecomunicacoes: a name of hardly more than one word, made of the beginnings of
     * the words of the other one, in their order. Words can be missing, but not the first.
     */
    private static boolean abbreviates(String abbreviation, String name) {
        if (abbreviation == null || name == null) {
            return false;
        }
        List<String> parts = List.of(NameSimilarity.normalize(abbreviation).split(" "));
        List<String> words = Arrays.stream(NameSimilarity.normalize(name).split(" ")).filter(word -> !SMALL_WORDS.contains(word)).toList();
        String first = parts.getFirst();
        return parts.size() <= 2 && words.size() >= 3 && first.length() >= 4 && first.length() <= 9 && !words.contains(first)
                && first.charAt(0) == words.getFirst().charAt(0) && madeOf(first, words);
    }

    private static boolean madeOf(String letters, List<String> words) {
        if (letters.isEmpty()) {
            return true;
        }
        for (int i = 0; i < words.size(); i++) {
            for (int length = Math.min(4, Math.min(letters.length(), words.get(i).length())); length > 0; length--) {
                if (letters.startsWith(words.get(i).substring(0, length)) && madeOf(letters.substring(length), words.subList(i + 1, words.size()))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Initials count here only from the first word on: "ADAPAC" is in the middle of those of American Academy of Dermatology
     * Association PAC, but is the American Dental Association.
     *
     * @return the only candidate whose name and this one are a name and its initials or its abbreviation. If there are two, it proves nothing
     */
    public static Optional<Item> abbreviated(String name, Collection<Item> candidates) {
        Set<String> initials = initials(candidates);
        List<Item> found = candidates.stream().filter(item -> sameInitials(name, item.name(), initials, String::startsWith)).toList();
        return found.size() == 1 ? Optional.of(found.getFirst()) : Optional.empty();
    }

    private static boolean hasInitials(String name, String initials, Set<String> others, BiPredicate<String, String> has) {
        // "I.B.E.W." and "AT&T" are one word as well
        return name != null && Arrays.stream(name.toLowerCase(Locale.ROOT).replaceAll("(?<=\\p{L})[.&](?=\\p{L})", "").split("[^\\p{L}\\p{N}]+"))
                .filter(word -> word.length() >= 3 && has.test(initials, word))
                .anyMatch(word -> others.stream().filter(other -> other.contains(word)).count() <= Math.max(2, others.size() / 20));
    }

    /** For each different name its initials and its words. */
    private static Set<String> initials(Collection<Item> items) {
        return items.stream().map(Item::name).filter(Objects::nonNull)
                .map(name -> initials(name) + " " + name.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    private static String initials(String name) {
        return name == null ? "" : Arrays.stream(name.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
                .filter(word -> !word.isEmpty() && !SMALL_WORDS.contains(word)).map(word -> word.substring(0, 1))
                .collect(Collectors.joining());
    }

    private static List<String> numbers(Item item) {
        return NUMBER.matcher(item.reference() + " " + item.description()).results().map(MatchResult::group).toList();
    }
}
