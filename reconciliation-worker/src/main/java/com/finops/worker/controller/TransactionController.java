package com.finops.worker.controller;

import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.CorrectionService;
import com.finops.worker.service.NotFoundException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class TransactionController {

    private final TransactionRepository transactions;
    private final CorrectionService corrections;

    @GetMapping("/transactions/{id}")
    TransactionView get(@PathVariable UUID id) {
        return transactions.findById(id).map(TransactionView::of)
                .orElseThrow(() -> new NotFoundException("Transaction"));
    }

    /** Adds a corrected version. {@code id} is the logical id, which all versions share. */
    @PostMapping("/transactions/{id}/corrections")
    TransactionView correct(@PathVariable UUID id, @Valid @RequestBody CorrectionService.Correction correction,
                            @CurrentUser String user) {
        return TransactionView.of(corrections.correct(id, correction, user));
    }

    /** All versions, newest first. */
    @GetMapping("/history/{id}")
    List<TransactionView> history(@PathVariable UUID id) {
        List<TransactionView> versions = transactions.findByLogicalTransactionIdOrderBySystemFromDesc(id)
                .stream().map(TransactionView::of).toList();
        if (versions.isEmpty()) {
            throw new NotFoundException("Transaction");
        }
        return versions;
    }

    /** The version that this system showed at the given time. */
    @GetMapping("/history/{id}/as-of")
    TransactionView asOf(@PathVariable UUID id, @RequestParam Instant asOf) {
        return transactions.findAsOf(id, asOf).map(TransactionView::of)
                .orElseThrow(() -> new NotFoundException("Transaction"));
    }
}
