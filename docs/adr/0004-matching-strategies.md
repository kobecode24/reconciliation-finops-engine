# 4. One class per matching method, the first match wins

**Status:** Replaced by [record 6](0006-matching-passes.md) on 2026-12-23

## Context

Transactions have to be matched in several ways: exactly, with rules, and by similarity.

## Decision

A `MatchStrategy` interface with three classes, tried in this order for each transaction. The first one that fits wins.

## Why it was replaced

- "The first one that fits" depends on the order of the rows. The same files in another order could give other matches.
- Each class was tested on its own and worked. The engine around them only compared rows with exactly the same amount and date, so the two tolerant
  classes never saw a pair they were made for. See the [case study](../case-study.md).
- It could only match one row with one row, not one payment with several invoices.
