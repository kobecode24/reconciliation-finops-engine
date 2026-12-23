package com.finops.worker.matching;

import org.apache.commons.text.similarity.JaroWinklerSimilarity;

import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Finds the ledger items that could belong to an open bank item, for a person or a model to choose
 * from. What no fee or discount explains is not offered, so nobody can choose it by mistake.
 */
public final class Candidates {

    /** Fees are a few dozen in any currency, discounts a few percent. */
    static final BigDecimal MAX_DIFFERENCE = new BigDecimal("50");
    static final BigDecimal MAX_DIFFERENCE_RATIO = new BigDecimal("0.05");
    static final int MAX_DAYS = 90;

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
        return ledger.stream()
                .filter(item -> possible(bank, item))
                .map(item -> new Rated(item, rate(bank, name, text, numbers, item, partners)))
                .sorted(Comparator.comparingDouble(Rated::rating).reversed()
                        .thenComparing(rated -> rated.item().date()).thenComparing(rated -> rated.item().id()))
                .limit(count).map(Rated::item).toList();
    }

    static boolean possible(Item bank, Item ledger) {
        BigDecimal difference = bank.amount().subtract(ledger.amount()).abs();
        return bank.currency().equals(ledger.currency())
                && bank.amount().signum() == ledger.amount().signum()
                && difference.compareTo(MAX_DIFFERENCE.max(ledger.amount().abs().multiply(MAX_DIFFERENCE_RATIO))) <= 0
                && Math.abs(ChronoUnit.DAYS.between(bank.date(), ledger.date())) <= MAX_DAYS;
    }

    private record Rated(Item item, double rating) {
    }

    private static double rate(Item bank, String name, String text, List<String> numbers, Item item,
                               Collection<String> partners) {
        String other = NameSimilarity.normalize(item.name());
        double party = partners.contains(item.name()) ? 1
                : Math.max(NameSimilarity.of(name, other), NameSimilarity.of(text, other));
        double reference = numbers.stream()
                .flatMap(a -> numbers(item).stream().map(b -> (double) JARO_WINKLER.apply(a, b)))
                .max(Double::compare).orElse(0.0);
        double limit = MAX_DIFFERENCE.max(item.amount().abs().multiply(MAX_DIFFERENCE_RATIO)).doubleValue();
        double amount = 1 - bank.amount().subtract(item.amount()).abs().doubleValue() / limit;
        double days = 1 - Math.abs(ChronoUnit.DAYS.between(bank.date(), item.date())) / (double) MAX_DAYS;
        // Weak similarities are noise: any two names share a few letters
        return 2 * Math.max(0, party - 0.6) / 0.4 + 2 * Math.max(0, reference - 0.8) / 0.2
                + (bank.amount().compareTo(item.amount()) == 0 ? 1 : 0.6 * amount) + 0.3 * days;
    }

    private static List<String> numbers(Item item) {
        return NUMBER.matcher(item.reference() + " " + item.description()).results().map(MatchResult::group).toList();
    }
}
