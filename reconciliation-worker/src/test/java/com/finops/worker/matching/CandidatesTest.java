package com.finops.worker.matching;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CandidatesTest {

    private static final LocalDate DAY = LocalDate.of(2026, 3, 10);

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            # bank | text                    | ledger   | reference | possible | why
            -100   | card                    | -100     | INV-20544 | true     | equal
            -975   | wire less fee           | -1000    | INV-20544 | true     | fee
            -1025  | wire                    | -1000    | INV-20544 | true     | fee on top
            -940   | wire                    | -1000    | INV-20544 | false    | too much for a fee
            -20    | card                    | -60      | INV-20544 | false    | a fee larger than the payment
            -9700  | invoice less 3% Skonto  | -10000   | INV-20544 | true     | discount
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

    private static Item item(Side side, String amount, String reference, String name, String text) {
        return new Item(UUID.randomUUID(), side, new BigDecimal(amount), "EUR", DAY, reference, name, text);
    }
}
