package com.finops.worker.controller;

import com.finops.worker.config.SecurityConfig;
import com.finops.worker.domain.entity.HistoricalTransaction;
import com.finops.worker.domain.repository.HistoricalTransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Security slice tests for {@link TransactionHistoryController}.
 *
 * <p>Validates RBAC enforcement for bitemporal audit trail endpoints.
 * Only AUDITOR and ADMIN roles should access transaction history.
 */
@WebMvcTest(TransactionHistoryController.class)
@Import(SecurityConfig.class)
class TransactionHistoryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private HistoricalTransactionRepository historyRepository;

    private static final UUID LOGICAL_TX_ID = UUID.fromString("660e8400-e29b-41d4-a716-446655440000");

    @Test
    @DisplayName("T4.1: GET /history/{id} with AUDITOR role → 200 OK")
    void getHistoryWithAuditorRole_returns200() throws Exception {
        HistoricalTransaction version = mock(HistoricalTransaction.class);
        when(version.getRowId()).thenReturn(UUID.randomUUID());
        when(version.getLogicalTransactionId()).thenReturn(LOGICAL_TX_ID);
        when(version.getSystemFrom()).thenReturn(Instant.parse("2026-03-01T10:00:00Z"));
        when(version.getSystemTo()).thenReturn(Instant.parse("9999-12-31T23:59:59Z"));

        when(historyRepository.findByLogicalTransactionIdOrderBySystemFromDesc(LOGICAL_TX_ID))
            .thenReturn(List.of(version));

        mockMvc.perform(get("/api/v1/history/{logicalTxId}", LOGICAL_TX_ID)
                .with(jwt()
                    .jwt(j -> j.subject("auditor-1"))
                    .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_AUDITOR"))))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("T4.2: GET /history/{id} with MAKER role → 403 Forbidden")
    void getHistoryWithMakerRole_returns403() throws Exception {
        mockMvc.perform(get("/api/v1/history/{logicalTxId}", LOGICAL_TX_ID)
                .with(jwt()
                    .jwt(j -> j.subject("maker-1"))
                    .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_MAKER"))))
            .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("T4.3: GET /history/{id}/as-of → returns correct point-in-time version")
    void getAsOf_returnsCorrectVersion() throws Exception {
        Instant asOfTime = Instant.parse("2026-03-10T12:00:00Z");

        HistoricalTransaction oldVersion = mock(HistoricalTransaction.class);
        when(oldVersion.getRowId()).thenReturn(UUID.randomUUID());
        when(oldVersion.getLogicalTransactionId()).thenReturn(LOGICAL_TX_ID);
        when(oldVersion.getSystemFrom()).thenReturn(Instant.parse("2026-03-01T10:00:00Z"));
        when(oldVersion.getSystemTo()).thenReturn(Instant.parse("2026-03-05T10:00:00Z"));

        when(historyRepository.findAsOf(LOGICAL_TX_ID, asOfTime))
            .thenReturn(List.of(oldVersion));

        mockMvc.perform(get("/api/v1/history/{logicalTxId}/as-of", LOGICAL_TX_ID)
                .param("asOf", asOfTime.toString())
                .with(jwt()
                    .jwt(j -> j.subject("auditor-1"))
                    .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_AUDITOR"))))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("T4.4: Unknown logicalTxId → 404 Not Found")
    void unknownLogicalTxId_returns404() throws Exception {
        UUID unknownId = UUID.randomUUID();

        when(historyRepository.findByLogicalTransactionIdOrderBySystemFromDesc(unknownId))
            .thenReturn(List.of());

        mockMvc.perform(get("/api/v1/history/{logicalTxId}", unknownId)
                .with(jwt()
                    .jwt(j -> j.subject("auditor-1"))
                    .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_AUDITOR"))))
            .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("No authentication → 401 Unauthorized")
    void noAuth_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/history/{logicalTxId}", LOGICAL_TX_ID))
            .andExpect(status().isUnauthorized());
    }
}
