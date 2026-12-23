package com.finops.worker.controller;

import com.finops.worker.domain.enums.BreakStatus;
import com.finops.worker.matching.BreakReason;
import com.finops.worker.service.BreakService;
import com.finops.worker.service.RunQueries;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The queue of open items. */
@RestController
@RequestMapping("/api/v1/breaks")
@RequiredArgsConstructor
class BreakController {

    private final RunQueries queries;
    private final BreakService breaks;

    @GetMapping
    Page<RunQueries.BreakView> list(@RequestParam(defaultValue = "OPEN") BreakStatus status,
                                    @RequestParam(required = false) UUID runId,
                                    @RequestParam(required = false) UUID accountId,
                                    @RequestParam(required = false) String assignee,
                                    @RequestParam(required = false) BreakReason reason,
                                    @RequestParam(defaultValue = "false") boolean overdue,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "50") int size) {
        return queries.breaks(new RunQueries.BreakFilter(status.name(), runId, accountId, assignee,
                reason == null ? null : reason.name(), overdue), PageRequest.of(page, Math.min(size, 200)));
    }

    @PostMapping("/{id}/assign")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void assign(@PathVariable UUID id, @Valid @RequestBody Assignment request, @CurrentUser String user) {
        breaks.assign(id, request.assignee(), request.dueDate(), user);
    }

    @GetMapping("/{id}/comments")
    List<BreakService.Comment> comments(@PathVariable UUID id) {
        return breaks.comments(id);
    }

    @PostMapping("/{id}/comments")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void comment(@PathVariable UUID id, @Valid @RequestBody Text request, @CurrentUser String user) {
        breaks.comment(id, request.text(), user);
    }

    @PostMapping("/{id}/close")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void close(@PathVariable UUID id, @Valid @RequestBody Text request, @CurrentUser String user) {
        breaks.close(id, request.text(), user);
    }

    record Assignment(@Size(max = 255) String assignee, @NotNull LocalDate dueDate) {
    }

    record Text(@NotBlank @Size(max = 2000) String text) {
    }
}
