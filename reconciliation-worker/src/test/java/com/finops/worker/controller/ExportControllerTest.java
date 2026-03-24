package com.finops.worker.controller;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Layer 2 controller test for {@link ExportController} using @WebMvcTest.
 *
 * <p><strong>Refinement #9:</strong> @AutoConfigureMockMvc(addFilters = false) is a
 * proactive guard for when Spring Security/Keycloak is added.
 * Currently NOT needed (no spring-security on classpath), but included for future-proofing.
 */
@WebMvcTest(ExportController.class)
@AutoConfigureMockMvc(addFilters = false)  // Refinement #9: bypass security when Keycloak lands
@DisplayName("ExportController — CSV Export Endpoints")
class ExportControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TransactionRepository transactionRepository;

    @Test
    @DisplayName("GET /api/v1/batches/{id}/export/csv → 200 with CSV content-type")
    void testBatchCsvExport() throws Exception {
        UUID batchId = UUID.randomUUID();
        when(transactionRepository.findAll()).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/batches/{batchId}/export/csv", batchId))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("attachment")));
    }

    @Test
    @DisplayName("GET /api/v1/review/export/csv → 200 with pending reviews CSV")
    void testPendingReviewsCsvExport() throws Exception {
        when(transactionRepository.findByMatchStatus(eq(MatchStatus.AI_SUGGESTED), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        mockMvc.perform(get("/api/v1/review/export/csv"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv"));
    }

    @Test
    @DisplayName("CSV export includes header row with expected columns")
    void testCsvHeaderRow() throws Exception {
        when(transactionRepository.findAll()).thenReturn(List.of());

        String csvBody = mockMvc.perform(get("/api/v1/batches/{batchId}/export/csv", UUID.randomUUID()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        org.assertj.core.api.Assertions.assertThat(csvBody)
                .contains("id,transaction_ref,amount,currency,transaction_date");
    }

    @Test
    @DisplayName("CSV export renders transaction data rows")
    void testCsvDataRows() throws Exception {
        UUID batchId = UUID.randomUUID();
        com.finops.worker.domain.entity.ReconciliationBatch mockBatch = new com.finops.worker.domain.entity.ReconciliationBatch();
        mockBatch.setId(batchId);

        Transaction tx = Transaction.builder()
                .transactionRef("REF-001")
                .amount(new BigDecimal("1000.50"))
                .currency("USD")
                .transactionDate(LocalDate.of(2025, 3, 20))
                .matchStatus(MatchStatus.UNMATCHED)
                .batch(mockBatch)
                .build();

        when(transactionRepository.findAll()).thenReturn(List.of(tx));

        String csvBody = mockMvc.perform(get("/api/v1/batches/{batchId}/export/csv", batchId))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        org.assertj.core.api.Assertions.assertThat(csvBody)
                .contains("REF-001")
                .contains("1000.50")
                .contains("USD");
    }
}
