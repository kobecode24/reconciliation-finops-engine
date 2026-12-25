package com.finops.worker.matching;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class CandidatesTest {

    private static final LocalDate DAY = LocalDate.of(2026, 3, 10);

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            # bank | text                    | ledger   | reference | possible | why
            -100   | card                    | -100     | INV-20544 | true     | equal
            -975   | wire less fee           | -1000    | INV-20544 | true     | fee
            -1025  | wire                    | -1000    | INV-20544 | true     | fee on top
            -950   | wire                    | -1000    | INV-20544 | true     | the largest fee
            -949.99 | wire                   | -1000    | INV-20544 | false    | too much for a fee
            -20    | card                    | -60      | INV-20544 | false    | a fee larger than the payment
            -9700  | invoice less 3% Skonto  | -10000   | INV-20544 | true     | discount
            -9500  | descuento               | -10000   | INV-20544 | true     | the largest discount
            -9499.99 | descuento             | -10000   | INV-20544 | false    | too much for a discount
            -9700  | invoice                 | -10000   | INV-20544 | false    | nobody mentions a discount
            -10300 | Skonto                  | -10000   | INV-20544 | false    | a discount is never on top
            100    | refund                  | -100     | INV-20544 | false    | other direction
            -100   | payment INV-20931       | -100     | INV-20544 | false    | names another invoice
            -100   | payment INV 2054        | -100     | INV-20544 | true     | a digit is missing
            -100   | payment INV 25044       | -100     | INV-20544 | true     | two digits are swapped
            -100   | card 20931              | -100     | INV-20544 | true     | a card number is no invoice
            """)
    void possible(String bank, String text, String ledger, String reference, boolean possible, String why) {
        assertThat(Candidates.possible(item(Side.BANK, bank, null, "X", text), item(Side.ERP, ledger, reference, "Y", null)))
                .as(why).isEqualTo(possible);
    }

    @Test
    @DisplayName("the name, a reference with a typo and what was decided before count more than an equal amount")
    void order() {
        Item bank = item(Side.BANK, "-975", null, "STRBCKS 0423", "INV 2054");
        Item sameName = item(Side.ERP, "-1000", null, "Starbucks Coffee", null);
        Item sameReference = item(Side.ERP, "-1000", "INV-20544", "Other", null);
        Item known = item(Side.ERP, "-1000", null, "Riverside Catering", null);
        Item sameAmount = item(Side.ERP, "-975", null, "Hansen Shipping", null);
        assertThat(Candidates.closest(bank, List.of(sameAmount, sameName, known, sameReference),
                List.of("Riverside Catering"), 3)).containsExactlyInAnyOrder(sameName, sameReference, known);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            the closer amount    | -100, INV-1, Other, 0       | -120, INV-1, Other, 0
            the closer date      | -100, INV-1, Other, 1       | -100, INV-1, Other, 40
            the name             | -120, INV-1, Hansen Ship, 9 | -100, INV-1, Other, 0
            the name in the text | -120, INV-1, Riverside, 9   | -100, INV-1, Other, 0
            the number           | -120, INV-98765, Other, 9   | -100, INV-11111, Other, 0
            """)
    void betterCandidateComesFirst(String why, String better, String worse) {
        Item bank = new Item(UUID.randomUUID(), Side.BANK, new BigDecimal("-100"), "EUR", DAY, null, "HANSEN SHIP", "RIVERSIDE 9876");
        Item first = parse(better);
        Item second = parse(worse);
        assertThat(Candidates.closest(bank, List.of(second, first), List.of(), 2)).containsExactly(first, second);
        assertThat(Candidates.closest(bank, List.of(second, first), List.of(), 1)).containsExactly(first);
    }

    @ParameterizedTest
    @CsvSource({"90, EUR, true", "91, EUR, false", "-90, EUR, true", "0, USD, false"})
    void dateAndCurrency(int days, String currency, boolean possible) {
        Item bank = item(Side.BANK, "-100", null, "X", null);
        Item ledger = new Item(UUID.randomUUID(), Side.ERP, bank.amount(), currency, DAY.plusDays(days), null, "X", null);
        assertThat(Candidates.closest(bank, List.of(ledger), List.of(), 5).isEmpty()).isEqualTo(!possible);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            # name                              | shown                | why
            Harbour Dental Services Group       | Harbour Dental       | most candidates have the last two words
            Services Group                      | Services Group       | nothing would be left
            Quarry (Services Group) Ltd         | Quarry Ltd           | no empty brackets
            Olsen                               | Olsen                | nothing in common
            """)
    void commonWordsAreLeftOut(String name, String shown, String why) {
        List<Item> candidates = Stream.of("Alder", "Birch", "Cedar", "Dogwood", "Elm", "Fir")
                .map(tree -> item(Side.ERP, "-100", null, tree + " Services Group", null)).toList();
        assertThat(Candidates.withoutCommonWords(name, candidates)).as(why).isEqualTo(shown);
        assertThat(Candidates.withoutCommonWords(name, candidates.subList(0, 5))).as("too few to tell").isEqualTo(name);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            IBEW                 | International Brotherhood of Electrical Workers | true
            I.B.E.W. Local 3     | International Brotherhood of Electrical Workers | true
            Alder Timber Company | Alder Timber                                    | true
            Birch Services Group | Alder Services Group                            | false
            Services Group       | Alder Services Group                            | false
            ASG                  | Alder Services Group                            | true 
            EW                   | Electrical Workers                              | false
            Olsen Group          | Gum Research On Unusual Plants                  | false
            """)
    @DisplayName("words that many names share do not make two names the same")
    void sameName(String bank, String ledger, boolean same) {
        List<Item> candidates = Stream.of("Alder Services Group", "Cedar Services Group", "Dogwood Services Group", "Elm Services Group",
                "Fir Services Group", "Gum Services Group", ledger).map(name -> item(Side.ERP, "-100", null, name, null)).toList();
        assertThat(Candidates.sameName(bank, candidates.getLast(), candidates)).isEqualTo(same);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Embratel          | Empresa Brasileira de Telecomunicacoes S/A         | true
            CAGECE            | Companhia de Agua e Esgoto do Ceara                | true
            Fedex             | Federal Express Corporation of America             | true
            Compesa           | Companhia de Eletricidade do Acre                  | false
            Empresa           | Empresa Brasileira de Telecomunicacoes S/A         | false
            Emb Padaria Norte | Empresa Brasileira de Telecomunicacoes S/A         | false
            CEE               | Companhia Paulista Eletrica Estadual               | false
            Dental (ADAPAC)   | American Academy of Dermatology Association PAC    | false
            """)
    @DisplayName("an abbreviation has the beginnings of the words in their order, and is hardly more than one word")
    void abbreviation(String bank, String ledger, boolean same) {
        Item candidate = item(Side.ERP, "-100", null, ledger, null);
        assertThat(Candidates.abbreviated(bank, List.of(candidate, item(Side.ERP, "-100", null, "Hansen Shipping", null))).isPresent()).isEqualTo(same);
        assertThat(Candidates.abbreviated(bank, List.of(candidate, candidate))).as("two of them prove nothing").isEmpty();
    }

    private static Item parse(String text) {
        String[] cells = text.split(", ");
        return new Item(UUID.randomUUID(), Side.ERP, new BigDecimal(cells[0]), "EUR", DAY.minusDays(Integer.parseInt(cells[3])), cells[1], cells[2], null);
    }

    private static Item item(Side side, String amount, String reference, String name, String text) {
        return new Item(UUID.randomUUID(), side, new BigDecimal(amount), "EUR", DAY, reference, name, text);
    }
}
