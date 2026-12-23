package com.finops.worker.service;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.EventPublisher.Action;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Corrects imported transactions. The old version stays readable, see {@link Transaction}. */
@Service
@RequiredArgsConstructor
public class CorrectionService {

    private final TransactionRepository transactions;
    private final JdbcClient jdbc;
    private final EventPublisher events;

    /** Fields that are null stay as they are. */
    @Transactional
    public Transaction correct(UUID logicalId, Correction correction, String user) {
        Transaction current = transactions
                .findByLogicalTransactionIdAndSystemTo(logicalId, Transaction.CURRENT)
                .orElseThrow(() -> new NotFoundException("Transaction"));
        if (current.getMatchStatus() != MatchStatus.UNMATCHED) {
            // Otherwise a correction would be a way around the second person that unmatching needs
            throw new ConflictException("The transaction is part of a match. Take the match apart first");
        }
        // PostgreSQL stores microseconds. The time must move forward even if the clock does not
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (!now.isAfter(current.getSystemFrom())) {
            now = current.getSystemFrom().plus(1, ChronoUnit.MICROS);
        }
        LocalDate date = correction.date() == null ? current.getTransactionDate() : correction.date();
        Transaction corrected = current.toBuilder()
                .rowId(UUID.randomUUID())
                .version(null)
                .amount(correction.amount() == null ? current.getAmount() : correction.amount())
                .transactionDate(date)
                .transactionRef(correction.reference() == null ? current.getTransactionRef() : correction.reference())
                .counterparty(correction.counterparty() == null ? current.getCounterparty() : correction.counterparty())
                .correctedBy(user)
                .correctionReason(correction.reason())
                .validFrom(date.atStartOfDay(ZoneOffset.UTC).toInstant())
                .systemFrom(now)
                .build();

        current.setSystemTo(now);
        transactions.saveAndFlush(current); // frees the position in the file for the new version
        corrected = transactions.saveAndFlush(corrected);
        jdbc.sql("UPDATE breaks SET transaction_id = :new WHERE transaction_id = :old")
                .param("new", corrected.getRowId()).param("old", current.getRowId()).update();

        Map<String, Object> after = state(corrected);
        after.put("reason", correction.reason());
        events.audit("TRANSACTION_CORRECTED", Action.UPDATE, "Transaction", logicalId, user, state(current), after);
        return corrected;
    }

    private static Map<String, Object> state(Transaction transaction) {
        Map<String, Object> state = new HashMap<>();
        state.put("amount", transaction.getAmount());
        state.put("date", transaction.getTransactionDate());
        state.put("reference", transaction.getTransactionRef());
        state.put("counterparty", transaction.getCounterparty());
        return state;
    }

    public record Correction(
            @Digits(integer = 15, fraction = 4) BigDecimal amount,
            LocalDate date,
            @Size(max = 255) String reference,
            @Size(max = 255) String counterparty,
            @NotBlank @Size(max = 2000) String reason) {
    }
}
