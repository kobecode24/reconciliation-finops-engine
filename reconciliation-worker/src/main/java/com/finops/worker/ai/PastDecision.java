package com.finops.worker.ai;

/**
 * What was decided before about payments with the same name on the bank statement.
 *
 * @param ledgerName name of the ledger item it was compared with
 * @param confirmed  false: a person rejected it or took it apart
 * @param count      how often
 */
public record PastDecision(String ledgerName, boolean confirmed, long count) {
}
