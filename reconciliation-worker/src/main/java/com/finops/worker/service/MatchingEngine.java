package com.finops.worker.service;

import com.finops.worker.domain.entity.Transaction;
import com.finops.worker.domain.enums.MatchStatus;
import com.finops.worker.domain.repository.TransactionRepository;
import com.finops.worker.service.matching.MatchStrategy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Core matching engine — delegates to {@link MatchStrategy} implementations.
 *
 * <p>Each strategy gets its own pass over the batch, in priority order, so a weaker strategy
 * only sees what the stronger ones left unmatched:
 * <ol>
 *   <li>ExactMatchStrategy  — currency + amount + date + opposite source (confidence ≥ 95)</li>
 *   <li>RuleBasedMatchStrategy — weighted field scoring (confidence = score %)</li>
 *   <li>FuzzyMatchStrategy — tolerance-based approximate matching (confidence ≥ 70)</li>
 * </ol>
 *
 * <p>Pairs with equal amounts become {@code MATCHED}. Pairs whose amounts differ (fuzzy
 * tolerance) are linked as {@code DISCREPANCY}, so a difference is never closed silently.
 *
 * <p>Matching runs in memory after one bulk fetch. Candidates are found through an index on
 * currency, date and amount, so only transactions inside the strategy's range are compared.
 */
@Slf4j
@Service
public class MatchingEngine {

    private final TransactionRepository transactionRepository;
    private final List<MatchStrategy> strategies;

    private record DayKey(String currency, LocalDate date) {
    }

    /**
     * Unmatched transactions by currency and date, then sorted by amount. TreeMap orders
     * BigDecimal with compareTo(), so 150.50 and 150.5 are the same key.
     */
    private static final class CandidateIndex {
        private final Map<DayKey, TreeMap<BigDecimal, List<Transaction>>> days = new HashMap<>();

        void add(Transaction tx) {
            days.computeIfAbsent(dayKey(tx, 0), k -> new TreeMap<>())
                    .computeIfAbsent(tx.getAmount(), k -> new ArrayList<>())
                    .add(tx);
        }

        void remove(Transaction tx) {
            days.get(dayKey(tx, 0)).get(tx.getAmount()).removeIf(t -> t == tx);
        }

        List<Transaction> find(Transaction tx, int dateWindowDays, BigDecimal amountTolerance) {
            BigDecimal delta = tx.getAmount().abs().multiply(amountTolerance);
            BigDecimal min = tx.getAmount().subtract(delta);
            BigDecimal max = tx.getAmount().add(delta);

            List<Transaction> found = new ArrayList<>();
            for (int offset = -dateWindowDays; offset <= dateWindowDays; offset++) {
                TreeMap<BigDecimal, List<Transaction>> day = days.get(dayKey(tx, offset));
                if (day != null) {
                    day.subMap(min, true, max, true).values().forEach(found::addAll);
                }
            }
            return found;
        }

        private static DayKey dayKey(Transaction tx, int offset) {
            String currency = tx.getCurrency() == null ? null : tx.getCurrency().toUpperCase(Locale.ROOT);
            return new DayKey(currency, tx.getTransactionDate().plusDays(offset));
        }
    }

    /**
     * Constructor — Spring injects all MatchStrategy beans, sorted by priority.
     */
    public MatchingEngine(TransactionRepository transactionRepository, List<MatchStrategy> strategies) {
        this.transactionRepository = transactionRepository;
        this.strategies = strategies.stream()
                .sorted(Comparator.comparingInt(MatchStrategy::priority))
                .toList();

        log.info("MatchingEngine initialized with {} strategies: {}",
                strategies.size(),
                strategies.stream().map(MatchStrategy::strategyName).toList());
    }

    /**
     * Runs the matching algorithm on all unmatched transactions in a batch.
     *
     * <p>A failure on a single transaction is logged and skipped; the rest of the batch continues.
     *
     * @param batchId the batch to process
     * @return number of MATCHED pairs (discrepancy pairs are not counted)
     */
    @Transactional
    public int matchTransactions(UUID batchId) {
        List<Transaction> allUnmatched = transactionRepository
                .findByBatchIdAndMatchStatus(batchId, MatchStatus.UNMATCHED);

        log.info("Starting matching engine: batchId={}, unmatchedCount={}", batchId, allUnmatched.size());

        if (allUnmatched.isEmpty()) {
            return 0;
        }

        // One index per source type: a match always needs the opposite side
        Map<String, CandidateIndex> indexBySource = new HashMap<>();
        List<Transaction> matchable = new ArrayList<>(allUnmatched.size());
        for (Transaction tx : allUnmatched) {
            if (tx.getAmount() == null || tx.getTransactionDate() == null) {
                log.warn("Transaction {} has no amount or date, cannot be matched", tx.getRowId());
                continue;
            }
            matchable.add(tx);
            indexBySource.computeIfAbsent(tx.getSourceType(), k -> new CandidateIndex()).add(tx);
        }

        int matchCount = 0;
        int discrepancyCount = 0;
        int errorCount = 0;
        List<Transaction> toSave = new ArrayList<>();

        for (MatchStrategy strategy : strategies) {
            for (Transaction tx : matchable) {
                if (tx.getMatchStatus() != MatchStatus.UNMATCHED) {
                    continue; // Paired by a stronger strategy or an earlier transaction
                }
                try {
                    Transaction best = findBestCandidate(tx, strategy, indexBySource);
                    if (best == null) {
                        continue;
                    }
                    BigDecimal confidence = strategy.confidence(tx, best);
                    boolean sameAmount = tx.getAmount().compareTo(best.getAmount()) == 0;
                    MatchStatus status = sameAmount ? MatchStatus.MATCHED : MatchStatus.DISCREPANCY;

                    link(tx, best, status, confidence);
                    link(best, tx, status, confidence);
                    indexBySource.get(tx.getSourceType()).remove(tx);
                    indexBySource.get(best.getSourceType()).remove(best);
                    toSave.add(tx);
                    toSave.add(best);

                    if (sameAmount) {
                        matchCount++;
                    } else {
                        discrepancyCount++;
                    }
                    log.debug("Pair found: tx1={}, tx2={}, strategy={}, status={}, confidence={}",
                            tx.getRowId(), best.getRowId(), strategy.strategyName(), status, confidence);
                } catch (Exception e) {
                    errorCount++;
                    log.warn("Error matching transaction {}: {}", tx.getRowId(), e.getMessage());
                }
            }
        }

        if (!toSave.isEmpty()) {
            transactionRepository.saveAll(toSave);
        }

        log.info("Matching complete: batchId={}, matchesFound={}, discrepancies={}, errors={}",
                batchId, matchCount, discrepancyCount, errorCount);
        return matchCount;
    }

    /**
     * Best candidate for the strategy: highest confidence, then closest amount, then closest
     * date, then reference — so the result does not depend on row order among candidates.
     */
    private Transaction findBestCandidate(Transaction tx, MatchStrategy strategy,
                                          Map<String, CandidateIndex> indexBySource) {
        Comparator<Transaction> byQuality = Comparator
                .comparing((Transaction c) -> strategy.confidence(tx, c), Comparator.reverseOrder())
                .thenComparing(c -> c.getAmount().subtract(tx.getAmount()).abs())
                .thenComparing(c -> Math.abs(ChronoUnit.DAYS.between(tx.getTransactionDate(), c.getTransactionDate())))
                .thenComparing(Transaction::getTransactionRef, Comparator.nullsLast(Comparator.naturalOrder()));

        return indexBySource.entrySet().stream()
                .filter(e -> !e.getKey().equals(tx.getSourceType()))
                .flatMap(e -> e.getValue()
                        .find(tx, strategy.dateWindowDays(), strategy.amountTolerance()).stream())
                .filter(candidate -> strategy.matches(tx, candidate))
                .min(byQuality)
                .orElse(null);
    }

    private static void link(Transaction tx, Transaction other, MatchStatus status, BigDecimal confidence) {
        tx.setMatchStatus(status);
        tx.setMatchedWithId(other.getRowId());
        tx.setMatchConfidence(confidence);
    }
}
