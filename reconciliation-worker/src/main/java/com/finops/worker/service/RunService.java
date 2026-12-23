package com.finops.worker.service;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.domain.entity.Account;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.domain.entity.ReconciliationRun;
import com.finops.worker.domain.enums.GroupStatus;
import com.finops.worker.domain.enums.RunStatus;
import com.finops.worker.domain.repository.AccountRepository;
import com.finops.worker.domain.repository.BatchRepository;
import com.finops.worker.domain.repository.MatchGroupRepository;
import com.finops.worker.domain.repository.RunRepository;
import com.finops.worker.report.ReportService;
import com.finops.worker.service.BusinessMetrics.Result;
import com.finops.worker.service.EventPublisher.Action;
import com.finops.worker.storage.ObjectStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Life of a reconciliation run, from the start to the signature. */
@Service
@RequiredArgsConstructor
@Transactional
public class RunService {

    private static final List<GroupStatus> PENDING = List.of(GroupStatus.PROPOSED, GroupStatus.UNMATCH_PROPOSED);

    private final RunRepository runs;
    private final AccountRepository accounts;
    private final BatchRepository batches;
    private final MatchGroupRepository groups;
    private final RuleService rules;
    private final RunQueries queries;
    private final ReportService reports;
    private final ObjectStorage storage;
    private final SeparationOfDutiesValidator separationOfDuties;
    private final EventPublisher events;
    private final BusinessMetrics metrics;
    private final JdbcClient jdbc;

    /** Starts a run over everything that is open on the account until the end of the period. */
    public UUID start(UUID accountId, LocalDate from, LocalDate to, String user) {
        Account account = accounts.findById(accountId).orElseThrow(() -> new NotFoundException("Account"));
        if (runs.existsByAccountIdAndStatus(accountId, RunStatus.MATCHING)) {
            throw new ConflictException("Another run of this account is still working");
        }
        for (String side : List.of("BANK", "ERP")) {
            if (!hasOpenItems(accountId, side, to)) {
                throw new ConflictException("There are no open " + side + " transactions until " + to
                        + ". Upload a statement first");
            }
        }
        try {
            return create(ReconciliationRun.builder()
                    .name(account.getName() + " " + from + " to " + to)
                    .accountId(accountId).periodFrom(from).periodTo(to), user);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Another run of this account is still working");
        }
    }

    /** Starts the run of a file that holds both sides. Can be repeated without starting a second one. */
    public UUID startForSingleFile(UUID batchId) {
        ReconciliationBatch batch = batches.findById(batchId).orElseThrow(() -> new NotFoundException("Batch"));
        return runs.findByBatchId(batchId).map(ReconciliationRun::getId).orElseGet(() -> create(
                ReconciliationRun.builder().name(batch.getFileName()).batchId(batchId), batch.getUploadedBy()));
    }

    /**
     * Starts a run over everything that is open on the account of the batch. Does nothing if a run
     * has already looked at the batch: the import of the other side started it.
     *
     * @throws ConflictException if one side is missing or a run is already working
     */
    public void startAutomatically(UUID batchId) {
        boolean done = jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM transactions t WHERE t.batch_id = :batch
                          AND (t.match_group_id IS NOT NULL OR EXISTS (SELECT 1 FROM breaks b WHERE b.transaction_id = t.row_id)))""")
                .param("batch", batchId).query(Boolean.class).single();
        if (done) {
            return;
        }
        UUID accountId = batches.findById(batchId).orElseThrow(() -> new NotFoundException("Batch")).getAccountId();
        Period period = jdbc.sql("""
                        SELECT coalesce(min(t.transaction_date), current_date) AS first,
                               coalesce(max(t.transaction_date), current_date) AS last
                        FROM transactions t JOIN reconciliation_batches b ON b.id = t.batch_id
                        WHERE b.account_id = :account AND b.status = 'IMPORTED' AND t.match_status = 'UNMATCHED'
                          AND t.system_to = '9999-12-31T23:59:59Z'""")
                .param("account", accountId).query(Period.class).single();
        start(accountId, period.first(), period.last(), EventPublisher.SYSTEM);
    }

    private record Period(LocalDate first, LocalDate last) {
    }

    private UUID create(ReconciliationRun.ReconciliationRunBuilder builder, String user) {
        RuleService.RuleVersion rule = rules.current();
        ReconciliationRun run = runs.saveAndFlush(builder
                .ruleVersion(rule.version()).rules(rule.rules())
                .status(RunStatus.MATCHING).createdBy(user).build());
        events.audit("RUN_STARTED", Action.CREATE, "ReconciliationRun", run.getId(), user, null,
                Map.of("name", run.getName(), "ruleVersion", rule.version()));
        events.requestRun(run.getId());
        return run.getId();
    }

    @Transactional(readOnly = true)
    public int pendingProposals(UUID runId) {
        return groups.countByRunIdAndStatusIn(runId, PENDING);
    }

    public void requestReview(UUID runId, int proposals) {
        ReconciliationRun run = run(runId);
        if (run.getStatus() != RunStatus.MATCHING) {
            return;
        }
        run.setStatus(RunStatus.AWAITING_REVIEW);
        events.notify("RUN_AWAITING_REVIEW", runId, null, Map.of("name", run.getName(), "proposals", proposals));
    }

    public void complete(UUID runId) {
        ReconciliationRun run = run(runId);
        if (run.getStatus() == RunStatus.COMPLETED) {
            return;
        }
        metrics.finished("run", Result.COMPLETED);
        run.setStatus(RunStatus.COMPLETED);
        run.setCompletedAt(Instant.now());
        runs.flush();
        RunQueries.RunView view = queries.run(runId);
        Map<String, Object> state = Map.of("status", RunStatus.COMPLETED, "name", run.getName(),
                "matched", view.matched(), "discrepancies", view.discrepancies(), "open", view.open());
        events.audit("RUN_COMPLETED", Action.STATUS_CHANGE, "ReconciliationRun", runId, EventPublisher.SYSTEM, null, state);
        events.notify("RUN_COMPLETED", runId, run.getCreatedBy(), state);
    }

    public void fail(UUID runId, String message) {
        ReconciliationRun run = run(runId);
        metrics.finished("run", Result.ERROR);
        run.setStatus(RunStatus.FAILED);
        run.setErrorMessage(message);
        Map<String, Object> state = Map.of("status", RunStatus.FAILED, "name", run.getName(), "error", message);
        events.audit("RUN_FAILED", Action.STATUS_CHANGE, "ReconciliationRun", runId, EventPublisher.SYSTEM, null, state);
        events.notify("RUN_FAILED", runId, run.getCreatedBy(), state);
    }

    /**
     * Reminds of open items whose due date has passed.
     *
     * @return the next due date of an open item of this run, or null if none is left
     */
    public LocalDate remind(UUID runId, LocalDate today) {
        int overdue = jdbc.sql("SELECT count(*) FROM breaks WHERE run_id = :run AND status = 'OPEN' AND due_date <= :today")
                .param("run", runId).param("today", today).query(Integer.class).single();
        if (overdue > 0) {
            events.notify("BREAKS_OVERDUE", runId, run(runId).getCreatedBy(), Map.of("count", overdue));
        }
        return jdbc.sql("SELECT due_date FROM breaks WHERE run_id = :run AND status = 'OPEN' ORDER BY due_date LIMIT 1")
                .param("run", runId).query(LocalDate.class).optional().orElse(null);
    }

    /** Freezes the run and stores its report. The signer must not have started the run. */
    public void signOff(UUID runId, String note, String user) {
        ReconciliationRun run = run(runId);
        if (run.isSignedOff()) {
            throw new ConflictException("The run is already signed off");
        }
        if (run.getStatus() != RunStatus.COMPLETED || pendingProposals(runId) > 0) {
            throw new ConflictException("The run can be signed off when it is completed and no proposal is waiting");
        }
        separationOfDuties.validateReviewer(run.getCreatedBy(), user);
        run.setSignedOffBy(user);
        run.setSignedOffAt(Instant.now());
        run.setSignOffNote(note);
        runs.flush();

        byte[] report = reports.pdf(runId);
        String key = "tenants/%s/reports/%s.pdf".formatted(TenantContext.require(), runId);
        storage.put(key, report);
        run.setReportKey(key);
        run.setReportSha256(sha256(report));

        Map<String, Object> state = new HashMap<>();
        state.put("signedOffBy", user);
        state.put("note", note);
        state.put("reportSha256", run.getReportSha256());
        events.audit("RUN_SIGNED_OFF", Action.STATUS_CHANGE, "ReconciliationRun", runId, user, null, state);
    }

    private boolean hasOpenItems(UUID accountId, String side, LocalDate to) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM transactions t JOIN reconciliation_batches b ON b.id = t.batch_id
                        WHERE b.account_id = :account AND b.side = :side AND b.status = 'IMPORTED'
                          AND t.match_status = 'UNMATCHED' AND t.system_to = '9999-12-31T23:59:59Z'
                          AND t.transaction_date <= :to)""")
                .param("account", accountId).param("side", side).param("to", to).query(Boolean.class).single();
    }

    private ReconciliationRun run(UUID id) {
        return runs.findById(id).orElseThrow(() -> new NotFoundException("Run"));
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JVM has it
        }
    }
}
