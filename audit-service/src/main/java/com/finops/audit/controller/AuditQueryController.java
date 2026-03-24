package com.finops.audit.controller;

import com.finops.audit.domain.entity.AuditLog;
import com.finops.audit.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Audit trail query API — read-only access to the immutable audit log.
 */
@RestController
@RequestMapping("/api/v1/audit")
@RequiredArgsConstructor
public class AuditQueryController {

    private final AuditService auditService;

    /**
     * Paginated list of all audit log entries, newest first.
     * GET /api/v1/audit?page=0&size=20
     */
    @GetMapping
    public ResponseEntity<Page<AuditLog>> getAll(
            @PageableDefault(size = 20, sort = "createdAt",
                    direction = org.springframework.data.domain.Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(auditService.findAll(pageable));
    }

    /**
     * Query audit trail for a specific entity.
     * GET /api/v1/audit/entity/{entityType}/{entityId}?page=0&size=20
     */
    @GetMapping("/entity/{entityType}/{entityId}")
    public ResponseEntity<Page<AuditLog>> getByEntity(
            @PathVariable String entityType,
            @PathVariable UUID entityId,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(
                auditService.findByEntity(entityType, entityId, pageable));
    }

    /**
     * Query audit trail for a specific actor (user).
     * GET /api/v1/audit/actor/{actor}?page=0&size=20
     */
    @GetMapping("/actor/{actor}")
    public ResponseEntity<Page<AuditLog>> getByActor(
            @PathVariable String actor,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(
                auditService.findByActor(actor, pageable));
    }
}
