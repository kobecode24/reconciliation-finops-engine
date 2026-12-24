package com.finops.worker.ai;

import com.finops.worker.matching.Item;
import com.finops.worker.matching.Side;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PrecedentTest {

    private static final Item RIVERSIDE = item("Riverside Catering");
    private static final Item HANSEN = item("Hansen Shipping");
    private static final Item NAMELESS = item(null);
    private static final PastDecision WAS_RIVERSIDE = new PastDecision("RIVERSIDE CATERING ", true, 2);

    @Test
    void whatPeopleConfirmedIsSuggested() {
        assertThat(Precedent.find(List.of(HANSEN, NAMELESS, RIVERSIDE), List.of(WAS_RIVERSIDE))).hasValueSatisfying(suggestion -> {
            assertThat(suggestion.candidate()).isSameAs(RIVERSIDE);
            assertThat(suggestion.reason()).contains("Riverside Catering before (2 times)");
            assertThat(suggestion.model()).isNull();
        });
    }

    @Test
    @DisplayName("in doubt the model is asked: nothing confirmed, also refused, or several that fit")
    void doubt() {
        assertThat(Precedent.find(List.of(HANSEN, NAMELESS), List.of(WAS_RIVERSIDE))).isEmpty();
        assertThat(Precedent.find(List.of(RIVERSIDE), List.of())).isEmpty();
        assertThat(Precedent.find(List.of(RIVERSIDE), List.of(new PastDecision("Riverside Catering", false, 1)))).isEmpty();
        assertThat(Precedent.find(List.of(RIVERSIDE), List.of(WAS_RIVERSIDE, new PastDecision("Riverside Catering", false, 1)))).isEmpty();
        assertThat(Precedent.find(List.of(RIVERSIDE, item("Riverside Catering")), List.of(WAS_RIVERSIDE))).isEmpty();
        assertThat(Precedent.find(List.of(RIVERSIDE, HANSEN), List.of(WAS_RIVERSIDE, new PastDecision("Hansen Shipping", true, 1)))).isEmpty();
    }

    private static Item item(String name) {
        return new Item(UUID.randomUUID(), Side.ERP, BigDecimal.TEN, "EUR", LocalDate.of(2026, 3, 1), null, name, null);
    }
}
