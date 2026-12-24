package com.finops.worker.pdf;

import com.finops.worker.pdf.StatementDraft.Row;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the transactions among the words of a statement. Banks print them in many ways, but nearly
 * always as lines that begin with a date and end with an amount, often followed by the new balance.
 *
 * <p>Nothing is guessed silently: a line that begins with a date and cannot be read completely
 * becomes a row with a doubt.
 */
final class StatementLayout {

    /** Below this, Tesseract was wrong often enough in the tests to let a person look. */
    private static final int MIN_CONFIDENCE = 80;

    private static final Pattern AMOUNT = Pattern.compile(
            "[(+-]?(\\d{1,3}(?:[.,' ]\\d{3})+|\\d+)[.,](\\d{2})\\)?(-|\\+|CR|DR|C|D|H|S)?");
    private static final Pattern THOUSANDS = Pattern.compile("[(+-]?\\d{1,3}");
    private static final Pattern REST_OF_AMOUNT = Pattern.compile("\\d{3}(?:[.,' ]\\d{3})*[.,]\\d{2}.{0,2}");
    private static final Set<String> SIGNS = Set.of("-", "+", "CR", "DR", "C", "D", "H", "S");
    private static final Pattern NUMERIC_DATE = Pattern.compile("(\\d{1,4})[./-](\\d{1,2})(?:[./-](\\d{4}|\\d{2})?)?");

    private static final Map<String, Integer> MONTHS = Map.ofEntries(
            Map.entry("jan", 1), Map.entry("feb", 2), Map.entry("fev", 2), Map.entry("mar", 3), Map.entry("mrz", 3),
            Map.entry("apr", 4), Map.entry("avr", 4), Map.entry("abr", 4), Map.entry("may", 5), Map.entry("mai", 5),
            Map.entry("jun", 6), Map.entry("juin", 6), Map.entry("jul", 7), Map.entry("juil", 7), Map.entry("aug", 8),
            Map.entry("aou", 8), Map.entry("ago", 8), Map.entry("sep", 9), Map.entry("set", 9), Map.entry("oct", 10),
            Map.entry("okt", 10), Map.entry("out", 10), Map.entry("nov", 11), Map.entry("dec", 12), Map.entry("dez", 12),
            Map.entry("dic", 12));

    private enum Column { DEBIT, CREDIT, AMOUNT, BALANCE }

    private static final Map<Column, Set<String>> HEADINGS = Map.of(
            Column.DEBIT, Set.of("debit", "debits", "withdrawal", "withdrawals", "out", "soll", "belastung", "lastschrift",
                    "debe", "cargo", "cargos", "debito", "saida", "saidas"),
            Column.CREDIT, Set.of("credit", "credits", "deposit", "deposits", "in", "haben", "gutschrift", "haber", "abono",
                    "abonos", "credito", "entrada", "entradas"),
            Column.AMOUNT, Set.of("amount", "betrag", "umsatz", "montant", "importe", "valor"),
            Column.BALANCE, Set.of("balance", "saldo", "solde", "kontostand"));

    private static final List<String> OPENING = List.of("opening balance", "beginning balance", "previous balance",
            "start balance", "balance brought forward", "alter saldo", "anfangssaldo", "alter kontostand", "saldovortrag",
            "solde initial", "ancien solde", "solde precedent", "saldo inicial", "saldo anterior");
    private static final List<String> CLOSING = List.of("closing balance", "ending balance", "new balance",
            "balance carried forward", "neuer saldo", "endsaldo", "schlusssaldo", "neuer kontostand", "nouveau solde",
            "solde final", "saldo final", "saldo atual", "saldo actual");

    private record Line(int page, List<Word> words) {
        String text() {
            return String.join(" ", words.stream().map(Word::text).toList());
        }

        float bottom() {
            return words.getFirst().bottom();
        }
    }

    /** @param sign -1 or 1 if printed next to the number, otherwise 0 */
    private record Number(Word word, BigDecimal value, int sign) {
        BigDecimal signed() {
            return sign < 0 ? value.negate() : value;
        }
    }

    /** Day, month and year as printed; the year is null if missing. */
    private record PrintedDate(int first, int second, Integer year, boolean named, int confidence, int words) {
    }

    private final List<Line> lines = new ArrayList<>();
    private final int pages;
    private final boolean scanned;
    private boolean monthFirst;
    private boolean dateOrderUnknown;
    private LocalDate newestDate;

    StatementLayout(List<List<Word>> pages, boolean scanned) {
        this.pages = pages.size();
        this.scanned = scanned;
        for (int i = 0; i < pages.size(); i++) {
            for (List<Word> words : rows(pages.get(i))) {
                lines.add(new Line(i + 1, words));
            }
        }
    }

    StatementDraft read() {
        findDateOrder();
        BigDecimal opening = null;
        BigDecimal closing = null;
        BigDecimal balance = null;
        Map<Column, Word> columns = Map.of();
        List<Row> rows = new ArrayList<>();
        Line last = null; // the last row, and the line above the current one that belongs to it
        Line above = null;
        List<Label> labels = new ArrayList<>(); // of balances that are printed below them

        for (Line line : lines) {
            for (Label label : List.copyOf(labels)) {
                Optional<Number> below = label.valueIn(line);
                if (below.isEmpty()) {
                    continue;
                }
                labels.remove(label);
                if (!label.opening()) {
                    closing = below.get().signed();
                } else if (opening == null) {
                    opening = below.get().signed();
                    balance = opening;
                }
            }
            labels.addAll(labels(line));
            Map<Column, Word> headings = headings(line);
            if (headings.size() >= 2 || headings.size() == 1 && startsWithDateHeading(line)) {
                columns = headings;
                // The text of a row can go on below the headings of the next page
                last = last != null && line.page() == last.page() + 1 ? last : null;
                above = line;
                continue;
            }
            List<Number> numbers = numbers(line);
            String text = plain(line.text());
            if (!numbers.isEmpty() && OPENING.stream().anyMatch(text::contains)) {
                if (opening == null) {
                    opening = numbers.getLast().signed();
                    balance = opening;
                }
                last = null;
            } else if (!numbers.isEmpty() && CLOSING.stream().anyMatch(text::contains)) {
                closing = numbers.getLast().signed();
                last = null;
            } else {
                Optional<PrintedDate> date = date(line.words(), 0);
                if (date.isPresent() && (!numbers.isEmpty() || columns.size() > 0 && line.words().size() > 2)) {
                    Reading reading = row(line, date.get(), numbers, columns, balance);
                    balance = reading.balance();
                    rows.add(reading.row());
                    last = line;
                    above = line;
                } else if (last != null && numbers.isEmpty() && continues(last, above, line)) {
                    Row row = rows.removeLast();
                    rows.add(new Row(row.page(), row.date(), (row.text() + " " + line.text()).strip(), row.amount(), row.doubt()));
                    above = line;
                } else {
                    last = null;
                }
            }
        }
        return new StatementDraft(opening, closing, rows, pages, scanned, doubts(opening, closing, rows));
    }

    // ── Balances in a summary ─────────────────────────────────────────

    /** The name of a balance without a number behind it. */
    private record Label(boolean opening, Line line, Word word) {

        /** @return the number right below the label, not one of a neighbour */
        Optional<Number> valueIn(Line next) {
            return numbers(next).stream()
                    .filter(number -> {
                        // The number is often printed larger than its label
                        float height = Math.max(word.height(), number.word().height());
                        return next.page() == line.page() && number.word().bottom() - word.bottom() < 4 * height
                                && Math.abs(number.word().left() - word.left()) < 8 * height;
                    })
                    .min(Comparator.comparingDouble(number -> Math.abs(number.word().left() - word.left())));
        }
    }

    private static List<Label> labels(Line line) {
        if (!numbers(line).isEmpty()) {
            return List.of();
        }
        List<Label> labels = new ArrayList<>();
        for (int i = 0; i < line.words().size(); i++) {
            String rest = plain(String.join(" ", line.words().subList(i, line.words().size()).stream().map(Word::text).toList()));
            Word word = line.words().get(i);
            if (OPENING.stream().anyMatch(rest::startsWith)) {
                labels.add(new Label(true, line, word));
            } else if (CLOSING.stream().anyMatch(rest::startsWith)) {
                labels.add(new Label(false, line, word));
            }
        }
        return labels;
    }

    private static List<String> doubts(BigDecimal opening, BigDecimal closing, List<Row> rows) {
        List<String> doubts = new ArrayList<>();
        if (rows.isEmpty()) {
            doubts.add("No transactions were found");
        }
        if (opening == null) {
            doubts.add("The opening balance was not found");
        }
        if (closing == null) {
            doubts.add("The closing balance was not found");
        }
        if (opening != null && closing != null && rows.stream().allMatch(row -> row.amount() != null)) {
            BigDecimal calculated = rows.stream().map(Row::amount).reduce(opening, BigDecimal::add);
            if (calculated.compareTo(closing) != 0) {
                doubts.add("Opening balance and movements give %s, but the closing balance is %s"
                        .formatted(calculated.toPlainString(), closing.toPlainString()));
            }
        }
        return doubts;
    }

    // ── Rows ──────────────────────────────────────────────────────────

    /** @param balance after this row, null if unknown */
    private record Reading(Row row, BigDecimal balance) {
    }

    private Reading row(Line line, PrintedDate printed, List<Number> numbers, Map<Column, Word> columns, BigDecimal balance) {
        Set<String> doubts = new HashSet<>();
        LocalDate date = null;
        try {
            date = resolve(printed);
            if (dateOrderUnknown && !printed.named()) {
                doubts.add("The day and the month could be swapped");
            }
        } catch (DateTimeException e) {
            doubts.add("The date does not exist");
        }
        if (printed.confidence() < MIN_CONFIDENCE) {
            doubts.add("The date is hard to read");
        }

        Number amount = null;
        Number newBalance = null;
        int sign = 0;
        if (columns.isEmpty()) {
            amount = numbers.isEmpty() ? null : numbers.get(Math.max(0, numbers.size() - 2));
            newBalance = numbers.size() > 1 ? numbers.getLast() : null;
        } else {
            for (Number number : numbers) {
                switch (closest(columns, number.word())) {
                    case DEBIT -> {
                        amount = number;
                        sign = -1;
                    }
                    case CREDIT -> {
                        amount = number;
                        sign = 1;
                    }
                    case AMOUNT -> amount = number;
                    case BALANCE -> newBalance = number;
                }
            }
        }

        BigDecimal value = null;
        if (amount == null) {
            doubts.add("The amount is missing");
        } else {
            sign = amount.sign() != 0 ? amount.sign() : sign;
            boolean proven = false;
            if (newBalance != null && balance != null) {
                BigDecimal movement = newBalance.signed().subtract(balance);
                proven = movement.abs().compareTo(amount.value()) == 0 && (sign == 0 || sign == movement.signum());
                sign = proven ? movement.signum() : sign;
                if (!proven) {
                    doubts.add("The amount does not fit the balance in this row");
                }
            }
            value = sign < 0 ? amount.value().negate() : amount.value();
            if (sign == 0) {
                doubts.add("It is not clear whether the money came in or went out");
            }
            if (!proven && amount.word().confidence() < MIN_CONFIDENCE) {
                doubts.add("The amount is hard to read");
            }
        }

        List<Word> words = new ArrayList<>(line.words().subList(printed.words(), line.words().size()));
        date(line.words(), printed.words()).ifPresent(valueDate -> words.subList(0, valueDate.words()).clear());
        float firstNumber = numbers.stream().map(number -> number.word().left()).min(Float::compare).orElse(Float.MAX_VALUE);
        String text = String.join(" ", words.stream().filter(word -> word.right() <= firstNumber).map(Word::text).toList());
        String doubt = doubts.isEmpty() ? null : String.join(". ", doubts.stream().sorted().toList());
        // The printed balance, if there is one: then one wrong row does not make all others doubtful
        BigDecimal after = newBalance != null ? newBalance.signed()
                : balance == null || value == null ? null : balance.add(value);
        return new Reading(new Row(line.page(), date, text, value, doubt), after);
    }

    private static Column closest(Map<Column, Word> columns, Word number) {
        // Numbers are aligned with the right end of their heading, or centered below it
        return columns.entrySet().stream().min(Comparator.comparingDouble(column -> Math.min(
                Math.abs(column.getValue().right() - number.right()),
                Math.abs(column.getValue().center() - number.center())))).orElseThrow().getKey();
    }

    /** Longer texts go on in the next line, below the text of the row and close to it. */
    private static boolean continues(Line row, Line above, Line line) {
        Word first = line.words().getFirst();
        float distance = line.bottom() - above.bottom();
        boolean close = distance < 3 * Math.max(first.height(), above.words().getFirst().height())
                || row.page() != above.page(); // directly below the headings of the next page
        return line.page() == above.page() && close
                && first.left() > row.words().getFirst().left();
    }

    private static Map<Column, Word> headings(Line line) {
        Map<Column, Word> found = new java.util.EnumMap<>(Column.class);
        for (Word word : line.words()) {
            String text = plain(word.text()).replaceAll("[^a-z]", "");
            HEADINGS.forEach((column, names) -> {
                if (names.contains(text)) {
                    found.put(column, word);
                }
            });
        }
        return numbers(line).isEmpty() ? found : Map.of();
    }

    private static boolean startsWithDateHeading(Line line) {
        return Set.of("date", "datum", "data", "fecha", "buchung", "buchungstag", "valuta", "tag")
                .contains(plain(line.words().getFirst().text()).replaceAll("[^a-z]", ""));
    }

    /** Puts words with the same height on the page into one line, from left to right. */
    private static List<List<Word>> rows(List<Word> words) {
        List<List<Word>> rows = new ArrayList<>();
        for (Word word : words.stream().sorted(Comparator.comparingDouble(Word::middle)).toList()) {
            List<Word> current = rows.isEmpty() ? null : rows.getLast();
            if (current != null && word.middle() - current.getLast().middle() < 0.5 * Math.max(word.height(), current.getLast().height())) {
                current.add(word);
            } else {
                rows.add(new ArrayList<>(List.of(word)));
            }
        }
        rows.forEach(row -> row.sort(Comparator.comparingDouble(Word::left)));
        return rows;
    }

    // ── Amounts ───────────────────────────────────────────────────────

    private static List<Number> numbers(Line line) {
        List<Number> numbers = new ArrayList<>();
        List<Word> words = line.words();
        for (int i = 0; i < words.size(); i++) {
            Word word = words.get(i);
            // "1 234,56" and "- 5.00" are several words
            while (i + 1 < words.size() && near(word, words.get(i + 1))
                    && (THOUSANDS.matcher(word.text()).matches() && REST_OF_AMOUNT.matcher(words.get(i + 1).text()).matches()
                    || word.text().matches("[+-]") && words.get(i + 1).text().matches("\\d.*"))) {
                word = word.join(words.get(++i), word.text().matches("[+-]") ? "" : " ");
            }
            Matcher matcher = AMOUNT.matcher(word.text().replaceAll("[€$£]", ""));
            if (!matcher.matches()) {
                continue;
            }
            String text = matcher.group();
            String suffix = matcher.group(3);
            if (suffix == null && i + 1 < words.size() && near(word, words.get(i + 1)) && SIGNS.contains(words.get(i + 1).text())) {
                suffix = words.get(++i).text();
            }
            int sign = text.startsWith("-") || text.startsWith("(") ? -1 : text.startsWith("+") ? 1 : 0;
            if (suffix != null) {
                sign = Set.of("-", "DR", "D", "S").contains(suffix) ? -1 : 1;
            }
            numbers.add(new Number(word, new BigDecimal(matcher.group(1).replaceAll("\\D", "") + "." + matcher.group(2)), sign));
        }
        return numbers;
    }

    private static boolean near(Word a, Word b) {
        return b.left() - a.right() < 0.9 * Math.max(a.height(), b.height());
    }

    // ── Dates ─────────────────────────────────────────────────────────

    private static Optional<PrintedDate> date(List<Word> words, int from) {
        if (from >= words.size()) {
            return Optional.empty();
        }
        Word word = words.get(from);
        Matcher numeric = NUMERIC_DATE.matcher(word.text());
        if (numeric.matches() && (numeric.group(3) != null || !AMOUNT.matcher(word.text()).matches() || word.text().endsWith("."))) {
            int first = Integer.parseInt(numeric.group(1));
            int second = Integer.parseInt(numeric.group(2));
            if (numeric.group(1).length() == 4) { // 2026-03-01
                return numeric.group(3) == null ? Optional.empty() : Optional.of(new PrintedDate(
                        Integer.parseInt(numeric.group(3)), second, first, true, word.confidence(), 1));
            }
            Integer year = numeric.group(3) == null ? null : Integer.valueOf(numeric.group(3));
            return Optional.of(new PrintedDate(first, second, year == null || year > 99 ? year : Integer.valueOf(2000 + year),
                    false, word.confidence(), 1));
        }
        // "03 Mar 2026", "3 Mar", "03-Mar-26", "Mar 3"
        List<String> parts = new ArrayList<>();
        int used = 0;
        int confidence = 100;
        for (int i = from; i < words.size() && parts.size() < 3 && i < from + 3; i++) {
            for (String part : words.get(i).text().split("[-./]")) {
                parts.add(plain(part));
            }
            used++;
            confidence = Math.min(confidence, words.get(i).confidence());
            if (parts.size() >= 2 && (i + 1 >= words.size() || !words.get(i + 1).text().matches("20\\d\\d"))) {
                break;
            }
        }
        if (parts.size() < 2) {
            return Optional.empty();
        }
        Integer month = MONTHS.getOrDefault(shorten(parts.get(1)), MONTHS.get(shorten(parts.get(0))));
        String day = MONTHS.containsKey(shorten(parts.get(1))) ? parts.get(0) : parts.get(1);
        if (month == null || !day.matches("\\d{1,2}")) {
            return Optional.empty();
        }
        Integer year = parts.size() > 2 && parts.get(2).matches("\\d{2}|\\d{4}") ? Integer.valueOf(parts.get(2)) : null;
        return Optional.of(new PrintedDate(Integer.parseInt(day), month, year == null || year > 99 ? year : Integer.valueOf(2000 + year),
                true, confidence, used));
    }

    private static String shorten(String month) {
        return month.startsWith("juin") || month.startsWith("juil") ? month.substring(0, 4)
                : month.length() > 3 && month.length() < 10 ? month.substring(0, 3) : month;
    }

    /** 13/02 can only be read one way, and then the whole statement is written that way. */
    private void findDateOrder() {
        boolean dayFirstSeen = false;
        boolean monthFirstSeen = false;
        boolean slashes = false;
        List<PrintedDate> withYear = new ArrayList<>();
        for (Line line : lines) {
            for (int i = 0; i < line.words().size(); i++) {
                Optional<PrintedDate> found = date(line.words(), i);
                if (found.isEmpty()) {
                    continue;
                }
                PrintedDate date = found.get();
                if (!date.named()) {
                    dayFirstSeen |= date.first() > 12 && date.second() <= 12;
                    monthFirstSeen |= date.second() > 12 && date.first() <= 12;
                    slashes |= line.words().get(i).text().contains("/");
                }
                if (date.year() != null) {
                    withYear.add(date);
                }
            }
        }
        monthFirst = monthFirstSeen && !dayFirstSeen;
        dateOrderUnknown = slashes && dayFirstSeen == monthFirstSeen;
        newestDate = withYear.stream().map(date -> {
            try {
                return resolve(date);
            } catch (DateTimeException e) {
                return null;
            }
        }).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
    }

    private LocalDate resolve(PrintedDate date) {
        int day = monthFirst && !date.named() ? date.second() : date.first();
        int month = monthFirst && !date.named() ? date.first() : date.second();
        if (date.year() != null) {
            return LocalDate.of(date.year(), month, day);
        }
        if (newestDate == null) {
            throw new DateTimeException("The statement shows no year");
        }
        // Without a year: the last such day before the end of the statement
        LocalDate candidate = LocalDate.of(newestDate.getYear(), month, day);
        return ChronoUnit.DAYS.between(newestDate, candidate) > 31 ? candidate.minusYears(1) : candidate;
    }

    private static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
