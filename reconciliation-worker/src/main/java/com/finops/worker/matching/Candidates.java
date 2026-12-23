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
                               Collection<String> partners) {
        String other = NameSimilarity.normalize(item.name());
        double party = partners.contains(item.name()) ? 1
                : Math.max(NameSimilarity.of(name, other), NameSimilarity.of(text, other));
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

    private static List<String> numbers(Item item) {
        return NUMBER.matcher(item.reference() + " " + item.description()).results().map(MatchResult::group).toList();
    }
}
