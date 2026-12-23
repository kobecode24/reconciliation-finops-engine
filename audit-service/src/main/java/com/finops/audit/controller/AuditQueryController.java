package com.finops.audit.controller;

import com.finops.audit.archive.AuditDigestService;
import com.finops.audit.domain.entity.AuditLog;
import com.finops.audit.domain.enums.AuditAction;
import com.finops.audit.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/audit")
@RequiredArgsConstructor
public class AuditQueryController {

    private final AuditService auditService;
    private final AuditDigestService digestService;

    /** Newest entries first. All filters are optional; the dates are inclusive and in UTC. */
    @GetMapping
    public Page<AuditLog> search(
            @RequestParam(required = false) AuditAction action,
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) UUID entityId,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return auditService.search(new AuditService.Filter(action, entityType, entityId, actor, from, to),
                PageRequest.of(page, Math.min(size, 200), Sort.by(Sort.Direction.DESC, "createdAt", "chainSeq")));
    }

    /**
     * Checks that no entry was changed or removed: recalculates the hash chain, and compares it
     * with the last digest in object storage, which a database administrator cannot rewrite.
     */
    @GetMapping("/verify")
    public Verification verify() {
        AuditService.ChainCheck chain = auditService.verifyChain();
        AuditDigestService.DigestCheck digest = digestService.compareWithLastDigest();
        return new Verification(
                chain.brokenAt() == null && digest.status() != AuditDigestService.Status.MISMATCH,
                chain.rows(), chain.brokenAt(), digest.status(), digest.date());
    }

    public record Verification(boolean intact, long entries, Long brokenAt,
                               AuditDigestService.Status digest, LocalDate digestDate) {
    }
}
