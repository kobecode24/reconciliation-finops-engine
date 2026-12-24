# 6. Matching in five passes, without a database

**Status:** Accepted 2026-12-23. Replaces [record 4](0004-matching-strategies.md).

## Context

A wrong match is worse than an open item: nobody looks at it again. And whoever repeats a reconciliation must get the same result.

## Decision

`Matcher` takes all open items at once and goes through five passes, from strict to tolerant: same reference, same amount, similar amount and name, one
payment for several invoices, other currency. What one pass matches is gone for the next ones. If two candidates fit equally well, it takes neither.

It is plain Java: items in, matches out, no database and no Spring.

## Consequences

- The result does not depend on the order of the rows. Tests check that with random data.
- `make mutation` changes this code in 292 ways, and the tests notice 89% of them.
- The rules (tolerance, days, group size) are data with a version, and each run stores which version it used.
- All open items of a run have to fit into memory. With a heap of 768 MB that is about 1.3 million, depending on the length of their texts. A larger run is
  refused with a message ([load test](../load-test.md)).

## What speaks against it

SQL could do the simple passes without loading the data. The passes are also fixed in code: a new kind of match needs a release.

## What would change our mind

Accounts with many millions of open items. Then the exact passes would move into the database, and only the rest would be loaded.
