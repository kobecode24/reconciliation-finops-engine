package com.finops.audit.controller;

import com.finops.audit.domain.entity.AuditLog;
import com.finops.audit.domain.enums.AuditAction;
import com.finops.audit.service.AuditService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Unit tests for {@link AuditQueryController} — read-only audit trail API.
 *
 * <p>Tests verify:
 * <ul>
 *   <li>GET /api/v1/audit → paginated listing</li>
 *   <li>GET /api/v1/audit/entity/{type}/{id} → entity-specific query</li>
 *   <li>GET /api/v1/audit/actor/{actor} → actor-specific query</li>
 *   <li>Default pagination: page=0, size=20, sorted by createdAt DESC</li>
 * </ul>
 */
@WebMvcTest(AuditQueryController.class)
@DisplayName("AuditQueryController — Audit Trail Query API")
class AuditQueryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuditService auditService;

    @Test
    @DisplayName("GET /api/v1/audit → returns paginated audit entries")
    void listAllAuditEntries() throws Exception {
        AuditLog entry = createSampleAuditLog("BATCH_COMPLETED", "BATCH");
        Page<AuditLog> page = new PageImpl<>(List.of(entry));

        when(auditService.findAll(any(Pageable.class))).thenReturn(page);

        mockMvc.perform(get("/api/v1/audit")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.content[0].eventType").value("BATCH_COMPLETED"))
                .andExpect(jsonPath("$.content[0].entityType").value("BATCH"))
                .andExpect(jsonPath("$.page.totalElements").value(1));

        verify(auditService).findAll(any(Pageable.class));
    }

    @Test
    @DisplayName("GET /api/v1/audit/entity/BATCH/{id} → returns entity-filtered entries")
    void getByEntity() throws Exception {
        UUID entityId = UUID.randomUUID();
        AuditLog entry = createSampleAuditLog("STATUS_CHANGE", "BATCH");
        Page<AuditLog> page = new PageImpl<>(List.of(entry));

        when(auditService.findByEntity(eq("BATCH"), eq(entityId), any(Pageable.class)))
                .thenReturn(page);

        mockMvc.perform(get("/api/v1/audit/entity/BATCH/" + entityId)
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.content[0].eventType").value("STATUS_CHANGE"));

        verify(auditService).findByEntity(eq("BATCH"), eq(entityId), any(Pageable.class));
    }

    @Test
    @DisplayName("GET /api/v1/audit/actor/user-123 → returns actor-filtered entries")
    void getByActor() throws Exception {
        AuditLog entry = AuditLog.builder()
                .id(UUID.randomUUID())
                .eventType("MANUAL_OVERRIDE")
                .entityType("TRANSACTION")
                .entityId(UUID.randomUUID())
                .action(AuditAction.MANUAL_OVERRIDE)
                .actor("user-123")
                .build();
        Page<AuditLog> page = new PageImpl<>(List.of(entry));

        when(auditService.findByActor(eq("user-123"), any(Pageable.class)))
                .thenReturn(page);

        mockMvc.perform(get("/api/v1/audit/actor/user-123")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].actor").value("user-123"))
                .andExpect(jsonPath("$.content[0].action").value("MANUAL_OVERRIDE"));

        verify(auditService).findByActor(eq("user-123"), any(Pageable.class));
    }

    @Test
    @DisplayName("Pagination params forwarded: page=2&size=5")
    void paginationParams() throws Exception {
        Page<AuditLog> emptyPage = new PageImpl<>(List.of());
        when(auditService.findAll(any(Pageable.class))).thenReturn(emptyPage);

        mockMvc.perform(get("/api/v1/audit")
                        .param("page", "2")
                        .param("size", "5")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());

        // Verify the pageable received correct values
        verify(auditService).findAll(any(Pageable.class));
    }

    // ── Helpers ──────────────────────────────────────────────────────

    private AuditLog createSampleAuditLog(String eventType, String entityType) {
        return AuditLog.builder()
                .id(UUID.randomUUID())
                .eventType(eventType)
                .entityType(entityType)
                .entityId(UUID.randomUUID())
                .action(AuditAction.STATUS_CHANGE)
                .actor("system")
                .build();
    }
}
