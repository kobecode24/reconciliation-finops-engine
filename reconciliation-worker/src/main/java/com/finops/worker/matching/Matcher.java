package com.finops.worker.matching;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Matches bank items with ERP items in five passes, from the strictest to the most tolerant. What
 * a pass matches is not available to the next ones.
 *
 * <p>Two properties hold for every pass, and the tests check them with random data:
 * <ul>
 *   <li>The result does not depend on the order of the items. No pass takes "the first fitting"
 *       candidate; it compares all of them.</li>
 *   <li>If two candidates fit equally well, none is taken and a person decides. A wrong match
 *       costs more than an open item. Only if it makes no difference which one is taken, as with
 *       five equal fees on one day, they are matched.</li>
 * </ul>
 */
public final class Matcher {

    /** More candidates than this would make the search for combinations slow and the result random. */
    private static final int MAX_GROUP_CANDIDATES = 20;
    /** With fewer different names in the ledger, nobody can say which words are common. */
    private static final int MIN_NAMES = 50;

    private final RuleSet rules;
    private final ExchangeRates rates;

    private final Map<Side, Map<UUID, Item>> open = new HashMap<>();
    private final Map<UUID, BreakReason> reasons = new HashMap<>();
    private final Map<String, String> normalizedNames = new HashMap<>();
    private final Map<String, Double> similarities = new HashMap<>();
    private final Map<String, Double> weights;
    /** For each side its names when they were needed first, and which of them are similar to a name of the other side. */
    private final Map<Side, List<String>> names = new HashMap<>();
    private final Map<Side, Map<String, List<String>>> similarNames = new HashMap<>();
    private final List<MatchResult.Group> groups = new ArrayList<>();

    private Matcher(Collection<Item> items, RuleSet rules, ExchangeRates rates) {
        this.rules = rules;
        this.rates = rates;
        open.put(Side.BANK, new LinkedHashMap<>());
        open.put(Side.ERP, new LinkedHashMap<>());
        items.stream().sorted(Item.BY_CONTENT)
                .forEach(item -> open.get(item.side()).put(item.id(), item));
        weights = wordWeights();
    }

    /**
     * Only the names in the ledger are counted. There every company has one name, at the bank the same shop can have
     * hundreds: "AMZN 2K4LM", "AMZN 7TR01". Its own name would look like a common word.
     */
    private Map<String, Double> wordWeights() {
        Set<String> names = new HashSet<>();
        open.get(Side.ERP).values().forEach(item -> names.add(name(item)));
        names.remove("");
        return names.size() < MIN_NAMES ? Map.of() : NameSimilarity.weights(names);
    }

    public static MatchResult match(Collection<Item> items, RuleSet rules, ExchangeRates rates) {
        Matcher matcher = new Matcher(items, rules, rates);
        matcher.matchReferences();
        matcher.matchExact();
        if (rules.maxGroupSize() > 1) {
            matcher.matchExplainedDifferences();
        }
        matcher.matchTolerant();
        if (rules.maxGroupSize() > 1) {
            matcher.matchDays();
            matcher.matchGroups();
        }
        if (rules.fxTolerancePercent().signum() > 0) {
            matcher.matchCurrencies();
        }
        return new MatchResult(List.copyOf(matcher.groups), matcher.explainOpenItems());
    }

    // ── Pass 1: same reference ────────────────────────────────────────

    /**
     * Connects items that name each other: equal references, or a reference that appears in the
     * other item's text ("Payment of INV-1 and INV-2"). A pair belongs together, even if the
     * amounts differ. If the names differ as well, a short number was only there twice by chance.
     * Larger clusters count only if their sums are equal.
     */
    private void matchReferences() {
        for (List<Item> cluster : referenceClusters()) {
            List<Item> bank = cluster.stream().filter(item -> item.side() == Side.BANK).toList();
            List<Item> erp = cluster.stream().filter(item -> item.side() == Side.ERP).toList();
            Item first = cluster.getFirst();
            if (cluster.stream().anyMatch(item -> !item.currency().equals(first.currency()))) {
                continue; // left to the currency pass
            }
            BigDecimal residual = sum(bank).subtract(sum(erp));
            if (bank.size() == 1 && erp.size() == 1) {
                if (sameDirection(bank.getFirst(), erp.getFirst())) {
                    boolean discrepancy = residual.abs().compareTo(rules.tolerance(erp.getFirst().amount())) > 0;
                    if (!discrepancy || !namesContradict(bank.getFirst(), erp.getFirst())) {
                        accept(MatchRule.REFERENCE, bank, erp, residual, first.currency(), discrepancy);
                    }
                }
            } else if (residual.signum() == 0) {
                accept(MatchRule.REFERENCE, bank, erp, residual, first.currency(), false);
            }
        }
    }

    /**
     * Items that are connected by references, directly or through others. This is where the matching
     * needs the most memory, so the connections are numbers in arrays instead of a set for each item.
     */
    private List<List<Item>> referenceClusters() {
        List<Item> items = Stream.concat(items(Side.BANK).stream(), items(Side.ERP).stream()).toList();
        int banks = open.get(Side.BANK).size();
        int[] parent = IntStream.range(0, items.size()).toArray();
        link(items, 0, banks, parent);
        link(items, banks, items.size(), parent);

        int[] size = new int[items.size()];
        for (int i = 0; i < parent.length; i++) {
            size[root(parent, i)]++;
        }
        Map<Integer, List<Item>> clusters = new LinkedHashMap<>();
        for (int i = 0; i < parent.length; i++) {
            int root = root(parent, i);
            if (size[root] > 1) {
                clusters.computeIfAbsent(root, k -> new ArrayList<>(size[root])).add(items.get(i));
            }
        }
        clusters.values().forEach(cluster -> cluster.sort(Item.BY_CONTENT));
        return List.copyOf(clusters.values());
    }

    /** Connects the items between {@code from} and {@code to} with those of the other side that mention them. */
    private void link(List<Item> items, int from, int to, int[] parent) {
        Map<String, Integer> last = new HashMap<>();
        int[] previous = new int[to - from]; // the item before with the same reference
        for (int i = from; i < to; i++) {
            String key = referenceKey(items.get(i).reference());
            if (key != null) {
                Integer before = last.put(key, i);
                previous[i - from] = before == null ? -1 : before;
            }
        }
        for (int i = 0; i < items.size(); i++) {
            if (i >= from && i < to) {
                continue; // the same side
            }
            Item item = items.get(i);
            for (String key : mentionedReferences(item)) {
                for (int other = last.getOrDefault(key, -1); other >= 0; other = previous[other - from]) {
                    if (daysBetween(item, items.get(other)) <= rules.referenceWindowDays()) {
                        parent[root(parent, i)] = root(parent, other);
                    }
                }
            }
        }
    }

    private static int root(int[] parent, int item) {
        while (parent[item] != item) {
            parent[item] = parent[parent[item]];
            item = parent[item];
        }
        return item;
    }

    private static Set<String> mentionedReferences(Item item) {
        Set<String> keys = new HashSet<>();
        keys.add(referenceKey(item.reference()));
        if (item.description() != null) {
            for (String word : item.description().split("[\\s,;:?/+]+")) {
                keys.add(referenceKey(word));
            }
        }
        keys.remove(null);
        return keys;
    }

    /** @return the reference without separators, or null if it is too short or generic to identify anything */
    static String referenceKey(String reference) {
        if (reference == null) {
            return null;
        }
        String key = reference.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "").replaceFirst("^0+", "");
        return key.length() >= 4 && key.matches(".*\\d.*") ? key : null;
    }

    // ── Pass 2: same amount ───────────────────────────────────────────

    private void matchExact() {
        // By amount and day: a bank can have thousands of equal fees in a year, but only some within a few days
        Map<List<Object>, List<Cluster>> erpByAmount = new HashMap<>();
        for (Cluster cluster : clusters(Side.ERP)) {
            erpByAmount.computeIfAbsent(List.of(amountKey(cluster.item()), cluster.item().date()), k -> new ArrayList<>()).add(cluster);
        }
        matchBestPairs(MatchRule.EXACT,
                bank -> daysAround(bank).flatMap(day -> erpByAmount.getOrDefault(List.of(amountKey(bank), day), List.of()).stream()).toList(),
                (bank, erp) -> {
                    long days = daysBetween(bank, erp);
                    if (days > rules.dateWindowDays() || namesContradict(bank, erp)) {
                        return null;
                    }
                    // Without a name, the nearest of several equal amounts would only be a guess
                    return similar(bank, erp) ? new Score(0, days) : new Score(1, 0);
                });
    }

    /** The days on which a single match is possible. */
    private Stream<LocalDate> daysAround(Item item) {
        return IntStream.rangeClosed(-rules.dateWindowDays(), rules.dateWindowDays()).mapToObj(item.date()::plusDays);
    }

    private static String amountKey(Item item) {
        return amountKey(item.currency(), item.amount());
    }

    private static String amountKey(String currency, BigDecimal amount) {
        return currency + amount.stripTrailingZeros().toPlainString();
    }

    // ── Pass 3: similar amount, same party ────────────────────────────

    private void matchTolerant() {
        Map<List<Object>, NavigableMap<BigDecimal, List<Cluster>>> erpByAmount = new HashMap<>();
        for (Cluster cluster : clusters(Side.ERP)) {
            erpByAmount.computeIfAbsent(List.of(cluster.item().currency(), cluster.item().date()), k -> new TreeMap<>())
                    .computeIfAbsent(cluster.item().amount(), k -> new ArrayList<>()).add(cluster);
        }
        matchBestPairs(MatchRule.TOLERANCE,
                bank -> {
                    // The tolerance belongs to the ERP amount; twice the bank's covers it safely
                    BigDecimal range = rules.tolerance(bank.amount()).multiply(BigDecimal.TWO);
                    return daysAround(bank).flatMap(day -> erpByAmount.getOrDefault(List.of(bank.currency(), day), new TreeMap<>())
                            .subMap(bank.amount().subtract(range), true, bank.amount().add(range), true)
                            .values().stream().flatMap(List::stream)).toList();
                },
                (bank, erp) -> {
                    BigDecimal difference = bank.amount().subtract(erp.amount()).abs();
                    long days = daysBetween(bank, erp);
                    if (difference.compareTo(rules.tolerance(erp.amount())) > 0 || !sameDirection(bank, erp)
                            || days > rules.dateWindowDays() || !similar(bank, erp)) {
                        return null;
                    }
                    return new Score(difference.doubleValue(), days);
                });
    }

    // ── Pass 4: one item settles several ──────────────────────────────

    /**
     * Everything that one party got or paid on a day is one sum on the other side, for example all fees. It is no search
     * for a combination that fits, so any number of parts is fine. The nearest day comes first.
     */
    private void matchDays() {
        for (int days = 0; days <= rules.dateWindowDays(); days++) {
            List<Combination> combinations = new ArrayList<>();
            for (Side side : Side.values()) {
                Map<List<Object>, List<Item>> singles = new HashMap<>();
                items(side).forEach(item -> singles.computeIfAbsent(List.of(amountKey(item), item.date()), k -> new ArrayList<>()).add(item));
                Map<List<Object>, List<Item>> parts = new HashMap<>();
                items(side.other()).stream().filter(item -> !name(item).isEmpty()).forEach(item -> parts.computeIfAbsent(
                        List.of(name(item), item.date(), item.currency(), item.amount().signum()), k -> new ArrayList<>()).add(item));
                for (List<Item> day : parts.values()) {
                    Item first = day.getFirst();
                    if (day.size() > 1) {
                        String sum = amountKey(first.currency(), sum(day));
                        Stream.of(first.date().minusDays(days), first.date().plusDays(days)).distinct()
                                .flatMap(date -> singles.getOrDefault(List.of(sum, date), List.of()).stream())
                                .filter(single -> similar(single, first))
                                .forEach(single -> combinations.add(new Combination(single, day)));
                    }
                }
            }
            Map<UUID, Integer> uses = uses(combinations);
            combinations.stream().filter(combination -> combination.isOnly(uses)).forEach(this::accept);
        }
    }

    private void matchGroups() {
        List<Combination> combinations = combinations(true);
        Map<UUID, Integer> uses = uses(combinations);
        for (Combination combination : combinations) {
            if (combination.isOnly(uses)) {
                accept(combination);
            } else {
                combination.all().forEach(item -> reasons.put(item.id(), BreakReason.AMBIGUOUS));
            }
        }
    }

    /**
     * One part alone is so close to the payment that the next pass would take it and leave the other parts open. A sum
     * that is exact explains the difference, so it comes first. In doubt, the later passes decide.
     */
    private void matchExplainedDifferences() {
        List<Combination> combinations = combinations(false);
        Map<UUID, Integer> uses = uses(combinations);
        combinations.stream().filter(combination -> combination.isOnly(uses) && combination.parts().stream().anyMatch(part ->
                combination.single().amount().subtract(part.amount()).abs().compareTo(rules.tolerance(part.amount())) <= 0))
                .forEach(this::accept);
    }

    /** @param explain whether to note why an item stays open */
    private List<Combination> combinations(boolean explain) {
        List<Combination> combinations = new ArrayList<>();
        for (Side side : Side.values()) {
            ByName<Item> othersByName = byName(side.other(), items(side.other()), item -> item);
            for (Item single : items(side)) {
                combinations.addAll(findCombinations(single, othersByName, explain));
            }
        }
        return combinations;
    }

    /** An item that is part of more than one solution makes all of them doubtful. */
    private static Map<UUID, Integer> uses(List<Combination> combinations) {
        Map<UUID, Integer> uses = new HashMap<>();
        combinations.forEach(combination -> combination.all()
                .forEach(item -> uses.merge(item.id(), 1, Integer::sum)));
        return uses;
    }

    private void accept(Combination combination) {
        List<Item> single = List.of(combination.single());
        boolean bankPays = combination.single().side() == Side.BANK;
        accept(MatchRule.AGGREGATE, bankPays ? single : combination.parts(),
                bankPays ? combination.parts() : single, BigDecimal.ZERO,
                combination.single().currency(), false);
    }

    private List<Combination> findCombinations(Item single, ByName<Item> othersByName, boolean explain) {
        List<Item> candidates = othersByName.similar(single)
                .filter(other -> other.currency().equals(single.currency())
                        && sameDirection(single, other)
                        && other.amount().abs().compareTo(single.amount().abs()) < 0
                        && daysBetween(single, other) <= rules.groupWindowDays())
                .limit(MAX_GROUP_CANDIDATES + 1L)
                .sorted(Comparator.comparing((Item item) -> item.amount().abs()).reversed().thenComparing(Item.BY_CONTENT))
                .toList();
        if (candidates.size() > MAX_GROUP_CANDIDATES) {
            if (explain) {
                reasons.put(single.id(), BreakReason.TOO_MANY_CANDIDATES);
            }
            return List.of();
        }
        long[] amounts = candidates.stream().mapToLong(item -> units(item.amount())).toArray();
        return SubsetFinder.find(amounts, units(single.amount()), rules.maxGroupSize()).stream()
                .map(indexes -> new Combination(single,
                        Arrays.stream(indexes).mapToObj(candidates::get).toList()))
                .toList();
    }

    /** Amounts have at most four decimals, see the database column. */
    private static long units(BigDecimal amount) {
        return amount.abs().movePointRight(4).longValueExact();
    }

    private record Combination(Item single, List<Item> parts) {
        List<Item> all() {
            List<Item> all = new ArrayList<>(parts);
            all.add(single);
            return all;
        }

        boolean isOnly(Map<UUID, Integer> uses) {
            return all().stream().allMatch(item -> uses.get(item.id()) == 1);
        }
    }

    // ── Pass 5: different currencies ──────────────────────────────────

    /** Compares in the bank's currency with the rate of the day the money moved. */
    private void matchCurrencies() {
        if (Stream.of(Side.values()).flatMap(side -> items(side).stream()).map(Item::currency).distinct().count() < 2) {
            return; // the usual case, and comparing everything with everything takes long
        }
        List<Cluster> ledger = clusters(Side.ERP);
        ByName<Cluster> erpByName = byName(Side.ERP, ledger, Cluster::item);
        Map<String, List<Cluster>> erpByReference = new HashMap<>();
        for (Cluster cluster : ledger) {
            String key = referenceKey(cluster.item().reference());
            if (key != null) {
                erpByReference.computeIfAbsent(key, k -> new ArrayList<>()).add(cluster);
            }
        }
        matchBestPairs(MatchRule.FX,
                bank -> {
                    Set<Cluster> candidates = erpByName.similar(bank).collect(Collectors.toSet());
                    mentionedReferences(bank).forEach(key ->
                            candidates.addAll(erpByReference.getOrDefault(key, List.of())));
                    return candidates;
                },
                (bank, erp) -> {
                    if (bank.currency().equals(erp.currency()) || !sameDirection(bank, erp)) {
                        return null;
                    }
                    long days = daysBetween(bank, erp);
                    boolean sameReference = mentionedReferences(bank).contains(
                            Optional.ofNullable(referenceKey(erp.reference())).orElse(""));
                    if (days > (sameReference ? rules.referenceWindowDays() : rules.dateWindowDays())) {
                        return null;
                    }
                    Optional<BigDecimal> rate = rates.rate(erp.currency(), bank.currency(), bank.date());
                    if (rate.isEmpty()) {
                        reasons.put(bank.id(), BreakReason.FX_RATE_MISSING);
                        reasons.put(erp.id(), BreakReason.FX_RATE_MISSING);
                        return null;
                    }
                    BigDecimal difference = bank.amount().subtract(erp.amount().multiply(rate.get())).abs();
                    if (difference.compareTo(rules.fxTolerance(bank.amount())) > 0) {
                        return null;
                    }
                    return new Score(sameReference ? 0 : 1, difference.doubleValue());
                });
    }

    // ── Pairing ───────────────────────────────────────────────────────

    /** Items without any difference that matters. Which of them is matched makes no difference. */
    private record Cluster(List<Item> items) {
        Item item() {
            return items.getFirst();
        }
    }

    /** Lower is better, the first value counts more. */
    private record Score(double first, double second) implements Comparable<Score> {
        @Override
        public int compareTo(Score other) {
            return Comparator.comparingDouble(Score::first).thenComparingDouble(Score::second).compare(this, other);
        }
    }

    private record Pair(Cluster bank, Cluster erp, Score score) {
    }

    /**
     * Matches two clusters if each is the only best candidate of the other, then repeats with the
     * remaining ones. Whatever is still tied then goes to a person, except for equal payments.
     *
     * @param score null if the two do not fit at all
     */
    private void matchBestPairs(MatchRule rule, Function<Item, Collection<Cluster>> candidates,
                                BiFunction<Item, Item, Score> score) {
        List<Pair> pairs = new ArrayList<>();
        for (Cluster bank : clusters(Side.BANK)) {
            for (Cluster erp : candidates.apply(bank.item())) {
                Score value = score.apply(bank.item(), erp.item());
                if (value != null) {
                    pairs.add(new Pair(bank, erp, value));
                }
            }
        }
        while (!pairs.isEmpty()) {
            Map<Cluster, List<Pair>> best = new HashMap<>();
            for (Pair pair : pairs) {
                keepBest(best, pair.bank(), pair);
                keepBest(best, pair.erp(), pair);
            }
            Set<Cluster> done = new HashSet<>();
            for (Pair pair : pairs) {
                if (best.get(pair.bank()).equals(List.of(pair)) && best.get(pair.erp()).equals(List.of(pair))
                        && pair.bank().items().size() == pair.erp().items().size()) {
                    acceptPairs(rule, pair);
                    done.add(pair.bank());
                    done.add(pair.erp());
                }
            }
            if (done.isEmpty() && rule == MatchRule.EXACT) {
                done.addAll(matchEqualPayments(best));
            }
            if (done.isEmpty()) {
                pairs.forEach(pair -> {
                    pair.bank().items().forEach(item -> reasons.put(item.id(), BreakReason.AMBIGUOUS));
                    pair.erp().items().forEach(item -> reasons.put(item.id(), BreakReason.AMBIGUOUS));
                });
                return;
            }
            pairs.removeIf(pair -> done.contains(pair.bank()) || done.contains(pair.erp()));
        }
    }

    /**
     * The same amount, one party and one day on each side, for example five equal fees: it makes no difference which is
     * which, also if they have numbers. If one side has more of them, the rest stays open. But two invoices with different
     * numbers and only one payment are a question for a person.
     */
    private Set<Cluster> matchEqualPayments(Map<Cluster, List<Pair>> best) {
        Set<Cluster> seen = new HashSet<>();
        Set<Cluster> done = new HashSet<>();
        for (Map.Entry<Cluster, List<Pair>> start : best.entrySet()) {
            Set<Cluster> tied = tied(start.getKey(), best, seen);
            List<Item> bank = inOrder(tied, Side.BANK);
            List<Item> erp = inOrder(tied, Side.ERP);
            int count = Math.min(bank.size(), erp.size());
            if (count > 0 && start.getValue().getFirst().score().first() == 0 && equal(bank, false) && equal(erp, erp.size() > count)) {
                for (int i = 0; i < count; i++) {
                    accept(MatchRule.EXACT, List.of(bank.get(i)), List.of(erp.get(i)), BigDecimal.ZERO, bank.get(i).currency(), false);
                }
                done.addAll(tied);
            }
        }
        return done;
    }

    /**
     * All clusters that are connected with this one by pairs that are the best for both, so all of them have the same score.
     * A pair that is the best for only one of them does not count. Otherwise the result would depend on where the search begins.
     */
    private static Set<Cluster> tied(Cluster start, Map<Cluster, List<Pair>> best, Set<Cluster> seen) {
        Set<Cluster> tied = new HashSet<>();
        Deque<Cluster> next = new ArrayDeque<>(List.of(start));
        while (!next.isEmpty()) {
            Cluster cluster = next.pop();
            if (seen.add(cluster)) {
                tied.add(cluster);
                best.get(cluster).stream().filter(pair -> best.get(pair.bank()).contains(pair) && best.get(pair.erp()).contains(pair))
                        .forEach(pair -> next.addAll(List.of(pair.bank(), pair.erp())));
            }
        }
        return tied;
    }

    private static List<Item> inOrder(Set<Cluster> clusters, Side side) {
        return clusters.stream().flatMap(cluster -> cluster.items().stream()).filter(item -> item.side() == side)
                .sorted(Comparator.comparing((Item item) -> String.valueOf(item.reference())).thenComparing(Item.BY_CONTENT)).toList();
    }

    /** One party on one day. */
    private boolean equal(List<Item> items, boolean sameReference) {
        return items.stream().map(item -> List.of(name(item), item.date(),
                Optional.ofNullable(sameReference ? referenceKey(item.reference()) : null))).distinct().count() == 1;
    }

    private static void keepBest(Map<Cluster, List<Pair>> best, Cluster cluster, Pair pair) {
        List<Pair> current = best.computeIfAbsent(cluster, k -> new ArrayList<>());
        int comparison = current.isEmpty() ? -1 : pair.score().compareTo(current.getFirst().score());
        if (comparison < 0) {
            current.clear();
        }
        if (comparison <= 0) {
            current.add(pair);
        }
    }

    private void acceptPairs(MatchRule rule, Pair pair) {
        for (int i = 0; i < pair.bank().items().size(); i++) {
            Item bank = pair.bank().items().get(i);
            Item erp = pair.erp().items().get(i);
            BigDecimal residual = rule == MatchRule.FX
                    ? bank.amount().subtract(erp.amount().multiply(
                            rates.rate(erp.currency(), bank.currency(), bank.date()).orElseThrow()))
                    : bank.amount().subtract(erp.amount());
            accept(rule, List.of(bank), List.of(erp), residual, bank.currency(), false);
        }
    }

    private void accept(MatchRule rule, List<Item> bank, List<Item> erp, BigDecimal residual, String currency,
                        boolean discrepancy) {
        groups.add(new MatchResult.Group(rule, bank, erp,
                residual.setScale(4, RoundingMode.HALF_EVEN), currency, discrepancy));
        bank.forEach(item -> open.get(Side.BANK).remove(item.id()));
        erp.forEach(item -> open.get(Side.ERP).remove(item.id()));
    }

    private List<Cluster> clusters(Side side) {
        Map<List<Object>, List<Item>> equal = new LinkedHashMap<>();
        for (Item item : items(side)) {
            List<Object> key = List.of(amountKey(item), item.date(), name(item),
                    Optional.ofNullable(referenceKey(item.reference())));
            equal.computeIfAbsent(key, k -> new ArrayList<>()).add(item);
        }
        return equal.values().stream().map(Cluster::new).toList();
    }

    // ── Reasons ───────────────────────────────────────────────────────

    private Map<UUID, BreakReason> explainOpenItems() {
        Map<UUID, BreakReason> result = new LinkedHashMap<>();
        Map<List<Object>, Set<String>> matched = matchedNames();
        for (Side side : Side.values()) {
            Map<String, List<Item>> othersByAmount = new HashMap<>();
            items(side.other()).forEach(other ->
                    othersByAmount.computeIfAbsent(amountKey(other), k -> new ArrayList<>()).add(other));
            ByName<Item> othersByName = byName(side.other(), items(side.other()), item -> item);
            for (Item item : items(side)) {
                result.put(item.id(), isSurplus(item, matched, othersByAmount) ? BreakReason.SURPLUS
                        : Optional.ofNullable(reasons.get(item.id())).orElseGet(() -> explain(item, othersByAmount, othersByName)));
            }
        }
        return result;
    }

    /** The names of the matched items for each side, amount and day. Only for amounts that are open as well, all of them need too much memory. */
    private Map<List<Object>, Set<String>> matchedNames() {
        Set<String> amounts = Stream.of(Side.values()).flatMap(side -> items(side).stream()).map(Matcher::amountKey).collect(Collectors.toSet());
        Map<List<Object>, Set<String>> names = new HashMap<>();
        groups.stream().flatMap(group -> Stream.concat(group.bank().stream(), group.erp().stream()))
                .filter(item -> amounts.contains(amountKey(item)))
                .forEach(item -> names.computeIfAbsent(List.of(item.side(), amountKey(item), item.date()), k -> new HashSet<>()).add(name(item)));
        return names;
    }

    /** The other side has this payment, but it belongs to another item already and there is no second one. */
    private boolean isSurplus(Item item, Map<List<Object>, Set<String>> matched, Map<String, List<Item>> othersByAmount) {
        int window = rules.dateWindowDays();
        return IntStream.rangeClosed(-window, window).mapToObj(days -> List.<Object>of(item.side().other(), amountKey(item), item.date().plusDays(days)))
                .flatMap(key -> matched.getOrDefault(key, Set.of()).stream()).anyMatch(other -> similarity(name(item), other) >= rules.nameSimilarity())
                && othersByAmount.getOrDefault(amountKey(item), List.of()).stream()
                        .noneMatch(other -> daysBetween(item, other) <= window && !namesContradict(item, other));
    }

    private BreakReason explain(Item item, Map<String, List<Item>> othersByAmount,
                                ByName<Item> othersByName) {
        List<Item> sameAmount = othersByAmount.getOrDefault(amountKey(item), List.of());
        if (sameAmount.stream().anyMatch(other -> daysBetween(item, other) <= rules.dateWindowDays())) {
            return BreakReason.COUNTERPARTY_MISMATCH;
        }
        if (sameAmount.stream().anyMatch(other -> !namesContradict(item, other) && daysBetween(item, other) <= rules.referenceWindowDays())) {
            return BreakReason.DATE_OUT_OF_WINDOW;
        }
        boolean sameParty = othersByName.similar(item)
                .anyMatch(other -> sameDirection(item, other) && other.currency().equals(item.currency())
                        && daysBetween(item, other) <= rules.dateWindowDays());
        return sameParty ? BreakReason.AMOUNT_OUT_OF_TOLERANCE : BreakReason.NO_CANDIDATE;
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private List<Item> items(Side side) {
        return List.copyOf(open.get(side).values());
    }

    private <T> ByName<T> byName(Side side, List<T> values, Function<T, Item> item) {
        Map<String, List<T>> result = new HashMap<>();
        values.forEach(value -> result.computeIfAbsent(name(item.apply(value)), k -> new ArrayList<>()).add(value));
        // The passes only take items away, so no name is missing later
        names.computeIfAbsent(side, k -> result.keySet().stream().filter(name -> !name.isEmpty()).toList());
        return new ByName<>(side, result);
    }

    /** Compares two names only once in all passes: with many different names that takes longer than everything else. */
    private final class ByName<T> {
        private final Side side;
        private final Map<String, List<T>> values;

        private ByName(Side side, Map<String, List<T>> values) {
            this.side = side;
            this.values = values;
        }

        /** All with a similar name, none if the name is unknown. */
        Stream<T> similar(Item item) {
            String name = name(item);
            return name.isEmpty() ? Stream.of() : similarNames.computeIfAbsent(side, k -> new HashMap<>())
                    .computeIfAbsent(name, k -> names.get(side).stream()
                            .filter(other -> NameSimilarity.of(name, other, weights) >= rules.nameSimilarity()).toList())
                    .stream().flatMap(other -> values.getOrDefault(other, List.of()).stream());
        }
    }

    private String name(Item item) {
        return item.name() == null ? "" : normalizedNames.computeIfAbsent(item.name(), NameSimilarity::normalize);
    }

    private boolean similar(Item a, Item b) {
        return similarity(name(a), name(b)) >= rules.nameSimilarity();
    }

    /** Both names are known and they differ. */
    private boolean namesContradict(Item a, Item b) {
        return !name(a).isEmpty() && !name(b).isEmpty() && !similar(a, b);
    }

    private double similarity(String a, String b) {
        String key = a.compareTo(b) < 0 ? a + '|' + b : b + '|' + a;
        return similarities.computeIfAbsent(key, k -> NameSimilarity.of(a, b, weights));
    }

    private static boolean sameDirection(Item a, Item b) {
        return a.amount().signum() == b.amount().signum();
    }

    private static long daysBetween(Item a, Item b) {
        LocalDate first = a.date();
        return Math.abs(ChronoUnit.DAYS.between(first, b.date()));
    }

    private static BigDecimal sum(List<Item> items) {
        return items.stream().map(Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
