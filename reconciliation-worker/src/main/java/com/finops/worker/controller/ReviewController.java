package com.finops.worker.controller;

import com.finops.worker.service.ConflictException;
import com.finops.worker.service.MatchGroupService;
import com.finops.worker.service.RunQueries;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Everything that waits for the decision of a second person. */
@RestController
@RequestMapping("/api/v1/review")
@RequiredArgsConstructor
class ReviewController {

    private final RunQueries queries;
    private final MatchGroupService matches;

    @GetMapping("/pending")
    Page<RunQueries.GroupView> pending(@RequestParam(required = false) UUID runId,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size) {
        return queries.pending(runId, PageRequest.of(page, Math.min(size, 100)));
    }

    @PostMapping("/{id}/approve")
    RunQueries.GroupView approve(@PathVariable UUID id, @Valid @RequestBody Approval request, @CurrentUser String user) {
        matches.decide(id, true, request.note(), user);
        return queries.group(id);
    }

    @PostMapping("/{id}/reject")
    RunQueries.GroupView reject(@PathVariable UUID id, @Valid @RequestBody Rejection request, @CurrentUser String user) {
        matches.decide(id, false, request.note(), user);
        return queries.group(id);
    }

    /** Approves the suggestions of the model from a confidence on, each one on its own. */
    @PostMapping("/bulk-approve")
    BulkResult bulkApprove(@Valid @RequestBody BulkApproval request, @CurrentUser String user) {
        List<UUID> candidates = matches.bulkCandidates(request.minConfidence());
        int approved = 0;
        for (UUID id : candidates) {
            try {
                matches.decide(id, true, "Bulk approval from %d%% confidence: %s"
                        .formatted(request.minConfidence(), request.note()), user);
                approved++;
            } catch (AccessDeniedException | ConflictException e) {
                // stays pending: the user uploaded one of the files, or somebody was faster
            }
        }
        return new BulkResult(approved, candidates.size() - approved);
    }

    record Approval(@Size(max = 2000) String note) {
    }

    record Rejection(@NotBlank @Size(max = 2000) String note) {
    }

    record BulkApproval(@Min(60) @Max(100) int minConfidence, @NotBlank @Size(max = 2000) String note) {
    }

    record BulkResult(int approved, int skipped) {
    }
}
