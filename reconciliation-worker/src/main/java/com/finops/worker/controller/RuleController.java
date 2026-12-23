package com.finops.worker.controller;

import com.finops.worker.matching.RuleSet;
import com.finops.worker.service.MatchingService;
import com.finops.worker.service.RuleService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** The matching rules. Runs in progress keep the version they were started with. */
@RestController
@RequestMapping("/api/v1/rules")
@RequiredArgsConstructor
class RuleController {

    private final RuleService rules;
    private final MatchingService matching;

    /** All versions, the one in use first. */
    @GetMapping
    List<RuleService.RuleVersion> history() {
        return rules.history();
    }

    @PostMapping
    RuleService.RuleVersion change(@Valid @RequestBody NewRules request, @CurrentUser String user) {
        return rules.change(request.rules(), request.comment(), request.basedOn(), user);
    }

    /** Shows what the rules would have done in an earlier run, without changing anything. */
    @PostMapping("/preview")
    MatchingService.Preview preview(@Valid @RequestBody PreviewRequest request) {
        return matching.preview(request.runId(), request.rules());
    }

    record NewRules(@NotNull @Valid RuleSet rules, @NotBlank @Size(max = 500) String comment, int basedOn) {
    }

    record PreviewRequest(@NotNull UUID runId, @NotNull @Valid RuleSet rules) {
    }
}
