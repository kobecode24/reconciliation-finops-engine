package com.finops.worker.controller;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.finops.worker.domain.enums.GroupStatus;
import com.finops.worker.service.MatchGroupService;
import com.finops.worker.service.RunQueries;
import com.finops.worker.service.RunService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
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
import java.util.Set;
import java.util.UUID;

/** Reconciliation runs and their matches. */
@RestController
@RequestMapping("/api/v1/runs")
@RequiredArgsConstructor
class RunController {

    private final RunService runs;
    private final RunQueries queries;
    private final MatchGroupService matches;

    @GetMapping
    Page<RunQueries.RunView> list(@RequestParam(required = false) UUID accountId,
                                  @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size) {
        return queries.runs(accountId, PageRequest.of(page, Math.min(size, 100)));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    RunQueries.RunView start(@Valid @RequestBody NewRun request, @CurrentUser String user) {
        return queries.run(runs.start(request.accountId(), request.from(), request.to(), user));
    }

    @GetMapping("/{id}")
    RunDetail get(@PathVariable UUID id) {
        return new RunDetail(queries.run(id), queries.statements(id));
    }

    @GetMapping("/{id}/matches")
    Page<RunQueries.GroupView> matches(@PathVariable UUID id,
                                       @RequestParam(defaultValue = "PROPOSED,CONFIRMED,UNMATCH_PROPOSED") List<GroupStatus> status,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "50") int size) {
        return queries.groups(id, status, PageRequest.of(page, Math.min(size, 200)));
    }

    /** Proposes a match of open transactions. Somebody else has to approve it. */
    @PostMapping("/{id}/matches")
    @ResponseStatus(HttpStatus.CREATED)
    RunQueries.GroupView propose(@PathVariable UUID id, @Valid @RequestBody NewMatch request, @CurrentUser String user) {
        return queries.group(matches.propose(id, request.transactionIds(), request.reason(), user));
    }

    /** Proposes to take a match apart. Somebody else has to approve it. */
    @PostMapping("/{id}/matches/{matchId}/unmatch")
    RunQueries.GroupView unmatch(@PathVariable UUID id, @PathVariable UUID matchId, @Valid @RequestBody Reason request,
                                 @CurrentUser String user) {
        matches.proposeUnmatch(matchId, request.reason(), user);
        return queries.group(matchId);
    }

    @PostMapping("/{id}/sign-off")
    RunQueries.RunView signOff(@PathVariable UUID id, @Valid @RequestBody SignOff request, @CurrentUser String user) {
        runs.signOff(id, request.note(), user);
        return queries.run(id);
    }

    record RunDetail(@JsonUnwrapped RunQueries.RunView run,
                     List<RunQueries.StatementView> statements) {
    }

    record NewRun(@NotNull UUID accountId, @NotNull LocalDate from, @NotNull LocalDate to) {
        @AssertTrue(message = "must not be before the start")
        public boolean isPeriodValid() {
            return from == null || to == null || !to.isBefore(from);
        }
    }

    record NewMatch(@NotNull @Size(min = 2, max = 50) Set<UUID> transactionIds, @NotBlank @Size(max = 2000) String reason) {
    }

    record Reason(@NotBlank @Size(max = 2000) String reason) {
    }

    record SignOff(@Size(max = 2000) String note) {
    }
}
