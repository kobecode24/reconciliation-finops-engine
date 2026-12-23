package com.finops.worker.service;

import com.finops.worker.domain.entity.Break;
import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.BreakStatus;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.BreakRepository;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.EventPublisher.Action;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The queue of open items. */
@Service
@RequiredArgsConstructor
@Transactional
public class BreakService {

    private final BreakRepository breaks;
    private final TransactionRepository transactions;
    private final SeparationOfDutiesValidator separationOfDuties;
    private final JdbcClient jdbc;
    private final EventPublisher events;

    /** @param assignee null to give the item back to the queue */
    public void assign(UUID id, String assignee, LocalDate dueDate, String user) {
        Break item = openBreak(id);
        Map<String, Object> before = state(item);
        item.setAssignee(assignee);
        item.setDueDate(dueDate);
        events.audit("BREAK_ASSIGNED", Action.UPDATE, "Break", id, user, before, state(item));
    }

    public void comment(UUID id, String text, String user) {
        if (!breaks.existsById(id)) {
            throw new NotFoundException("Break");
        }
        jdbc.sql("INSERT INTO break_comments (break_id, author, text) VALUES (:id, :user, :text)")
                .param("id", id).param("user", user).param("text", text).update();
        events.audit("BREAK_COMMENTED", Action.UPDATE, "Break", id, user, null, Map.of("comment", text));
    }

    @Transactional(readOnly = true)
    public List<Comment> comments(UUID id) {
        return jdbc.sql("SELECT author, text, created_at FROM break_comments WHERE break_id = :id ORDER BY created_at")
                .param("id", id).query(Comment.class).list();
    }

    /** Settles an item without a match, for example a bank fee that was booked by hand. */
    public void close(UUID id, String note, String user) {
        Break item = openBreak(id);
        Transaction transaction = transactions.findById(item.getTransactionId()).orElseThrow();
        if (transaction.getMatchStatus() == MatchStatus.PROPOSED) {
            throw new ConflictException("There is a proposed match for this item. Decide on it first");
        }
        separationOfDuties.validateReviewer(transaction.getUploadedBy(), user);
        Map<String, Object> before = state(item);
        item.setStatus(BreakStatus.CLOSED);
        item.setClosedBy(user);
        item.setClosedAt(Instant.now());
        item.setCloseNote(note);
        Map<String, Object> after = state(item);
        after.put("note", note);
        events.audit("BREAK_CLOSED", Action.MANUAL_OVERRIDE, "Break", id, user, before, after);
    }

    private Break openBreak(UUID id) {
        Break item = breaks.findById(id).orElseThrow(() -> new NotFoundException("Break"));
        if (item.getStatus() != BreakStatus.OPEN) {
            throw new ConflictException("This item is already settled");
        }
        return item;
    }

    private static Map<String, Object> state(Break item) {
        Map<String, Object> state = new HashMap<>();
        state.put("status", item.getStatus());
        state.put("assignee", item.getAssignee());
        state.put("dueDate", item.getDueDate());
        state.put("transactionId", item.getTransactionId());
        return state;
    }

    public record Comment(String author, String text, Instant createdAt) {
    }
}
