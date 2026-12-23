package com.finops.worker.service;

import com.finops.worker.domain.TimeOrderedId;
import com.finops.worker.domain.entity.MatchGroup;
import com.finops.worker.domain.entity.ReconciliationRun;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.GroupStatus;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.MatchGroupRepository;
import com.finops.worker.domain.repository.RunRepository;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.matching.BreakReason;
import com.finops.worker.matching.MatchRule;
import com.finops.worker.matching.Side;
import com.finops.worker.service.EventPublisher.Action;
import com.finops.worker.workflow.WorkflowStarter;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Matches that people make, approve and take apart. Every change needs two of them: one proposes,
 * another one decides.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class MatchGroupService {

    private static final int MAX_MEMBERS = 50;

    private final MatchGroupRepository groups;
    private final RunRepository runs;
    private final TransactionRepository transactions;
    private final MatchStore store;
    private final SeparationOfDutiesValidator separationOfDuties;
    private final EventPublisher events;
    private final WorkflowStarter workflows;
    private final BusinessMetrics metrics;

    /** Proposes that the transactions belong together. */
    public UUID propose(UUID runId, Set<UUID> transactionIds, String reason, String user) {
        ReconciliationRun run = unlockedRun(runId);
        if (transactionIds.size() > MAX_MEMBERS) {
            throw new IllegalArgumentException("A match can have at most " + MAX_MEMBERS + " transactions");
        }
        List<Transaction> members = transactions.findByRowIdInAndSystemTo(transactionIds, Transaction.CURRENT);
        if (members.size() != transactionIds.size()) {
            throw new NotFoundException("Transaction");
        }
        if (members.stream().anyMatch(member -> member.getMatchStatus() != MatchStatus.UNMATCHED)) {
            throw new ConflictException("Only open transactions can be matched");
        }
        Map<Side, BigDecimal> sums = members.stream().collect(Collectors.groupingBy(Transaction::getSide,
                Collectors.reducing(BigDecimal.ZERO, Transaction::getAmount, BigDecimal::add)));
        if (sums.size() != 2) {
            throw new IllegalArgumentException("Choose at least one bank and one ERP transaction");
        }
        if (members.stream().map(Transaction::getCurrency).distinct().count() > 1) {
            throw new IllegalArgumentException("All transactions must have the same currency");
        }
        BigDecimal residual = sums.get(Side.BANK).subtract(sums.get(Side.ERP));
        BigDecimal tolerance = run.getRules().tolerance(sums.get(Side.ERP));
        MatchGroup group = MatchGroup.builder()
                .id(TimeOrderedId.next())
                .runId(runId)
                .rule(MatchRule.MANUAL)
                .status(GroupStatus.PROPOSED)
                .residual(residual)
                .currency(members.getFirst().getCurrency())
                .discrepancy(residual.abs().compareTo(tolerance) > 0)
                .confidence(MatchRule.MANUAL.confidence())
                .reason(reason)
                .proposedBy(user)
                .build();
        store.insert(Map.of(group, List.copyOf(transactionIds)));
        events.audit("MATCH_PROPOSED", Action.CREATE, "MatchGroup", group.getId(), user, null,
                Map.of("status", group.getStatus(), "transactions", transactionIds, "residual", residual, "reason", reason));
        return group.getId();
    }

    /** Proposes to take a confirmed match apart. It counts until somebody else approves. */
    public void proposeUnmatch(UUID groupId, String reason, String user) {
        MatchGroup group = group(groupId);
        unlockedRun(group.getRunId());
        if (group.getStatus() != GroupStatus.CONFIRMED) {
            throw new ConflictException("Only a confirmed match can be taken apart");
        }
        group.setStatus(GroupStatus.UNMATCH_PROPOSED);
        group.setProposedBy(user);
        group.setReason(reason);
        events.audit("UNMATCH_PROPOSED", Action.UPDATE, "MatchGroup", groupId, user,
                Map.of("status", GroupStatus.CONFIRMED), Map.of("status", group.getStatus(), "reason", reason));
    }

    /**
     * Decides on a proposal.
     *
     * @throws AccessDeniedException if the user proposed it or uploaded one of the files
     */
    public void decide(UUID groupId, boolean approve, String note, String user) {
        MatchGroup group = group(groupId);
        ReconciliationRun run = unlockedRun(group.getRunId());
        if (!group.getStatus().isPending()) {
            throw new ConflictException("This match is already decided");
        }
        List<Transaction> members = transactions.findByGroupId(groupId);
        checkSecondPerson(group, members, user);

        GroupStatus before = group.getStatus();
        List<UUID> ids = members.stream().map(Transaction::getRowId).toList();
        boolean unmatch = before == GroupStatus.UNMATCH_PROPOSED;
        if (approve != unmatch) { // approved match or refused separation
            group.setStatus(GroupStatus.CONFIRMED);
            store.setState(ids, group.isDiscrepancy() ? MatchStatus.DISCREPANCY : MatchStatus.MATCHED, groupId);
            store.closeBreaksAsMatched(ids, user);
        } else {
            group.setStatus(unmatch ? GroupStatus.UNMATCHED : GroupStatus.REJECTED);
            store.setState(ids, MatchStatus.UNMATCHED, null);
            BreakReason reason = unmatch ? BreakReason.UNMATCHED : BreakReason.REJECTED;
            store.openBreaks(run.getId(), ids.stream().collect(Collectors.toMap(Function.identity(), id -> reason)));
        }
        group.setDecidedBy(user);
        group.setDecidedAt(Instant.now());
        group.setDecisionNote(note);

        Map<String, Object> after = new HashMap<>();
        after.put("status", group.getStatus());
        after.put("rule", group.getRule());
        after.put("note", note);
        after.put("proposedBy", group.getProposedBy() == null ? group.getRule() : group.getProposedBy());
        after.put("transactions", ids);
        after.put("residual", group.getResidual());
        events.audit(unmatch ? "UNMATCH_DECIDED" : "MATCH_DECIDED", approve ? Action.MATCH : Action.REJECT,
                "MatchGroup", groupId, user, Map.of("status", before), after);
        metrics.decided(group);
        workflows.proposalDecided(run.getId());
    }

    /** Ids of the proposals a bulk approval would cover: from the model, with at least this confidence. */
    @Transactional(readOnly = true)
    public List<UUID> bulkCandidates(int minConfidence) {
        return groups.findByStatusAndDiscrepancyFalseAndConfidenceGreaterThanEqual(GroupStatus.PROPOSED, minConfidence)
                .stream().filter(group -> group.getRule() == MatchRule.AI)
                .map(MatchGroup::getId).toList();
    }

    private void checkSecondPerson(MatchGroup group, List<Transaction> members, String user) {
        if (group.getProposedBy() != null) {
            separationOfDuties.validateReviewer(group.getProposedBy(), user);
        }
        Set<String> uploaders = new LinkedHashSet<>();
        members.forEach(member -> uploaders.add(member.getUploadedBy()));
        uploaders.forEach(uploader -> separationOfDuties.validateReviewer(uploader, user));
    }

    private MatchGroup group(UUID id) {
        return groups.findById(id).orElseThrow(() -> new NotFoundException("Match"));
    }

    private ReconciliationRun unlockedRun(UUID id) {
        ReconciliationRun run = runs.findById(id).orElseThrow(() -> new NotFoundException("Run"));
        if (run.isSignedOff()) {
            throw new ConflictException("The run is signed off and cannot be changed");
        }
        return run;
    }
}
