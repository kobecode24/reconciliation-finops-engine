package com.finops.worker.workflow;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.service.MatchingService;
import com.finops.worker.service.RunService;
import com.finops.worker.service.SuggestionService;
import com.finops.worker.service.TooLargeException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

@Component
@RequiredArgsConstructor
public class RunActivitiesImpl implements RunActivities {

    private final MatchingService matching;
    private final SuggestionService suggestions;
    private final RunService runs;

    @Override
    public void match(WorkItem run) {
        try {
            Heartbeat.during(() -> TenantContext.run(run.tenantId(), () -> matching.match(run.id())));
        } catch (TooLargeException e) {
            throw Failures.userError(e.getMessage());
        }
    }

    @Override
    public void suggest(WorkItem run) {
        Heartbeat.during(() -> TenantContext.run(run.tenantId(), () -> suggestions.suggest(run.id())));
    }

    @Override
    public int countPendingProposals(WorkItem run) {
        return TenantContext.call(run.tenantId(), () -> runs.pendingProposals(run.id()));
    }

    @Override
    public void requestReview(WorkItem run, int proposals) {
        TenantContext.run(run.tenantId(), () -> runs.requestReview(run.id(), proposals));
    }

    @Override
    public void complete(WorkItem run) {
        TenantContext.run(run.tenantId(), () -> runs.complete(run.id()));
    }

    @Override
    public void markFailed(WorkItem run, String message) {
        TenantContext.run(run.tenantId(), () -> runs.fail(run.id(), message));
    }

    @Override
    public LocalDate remind(WorkItem run, LocalDate today) {
        return TenantContext.call(run.tenantId(), () -> runs.remind(run.id(), today));
    }
}
