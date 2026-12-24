# 8. The outbox is polled, without change data capture

**Status:** Accepted 2026-12-23

## Context

A change in the database and its event in Kafka must both happen or neither. No transaction covers both systems. So events are first stored in a table, in the same
transaction as the change, and sent afterwards (*transactional outbox*). Something has to read that table.

## Decision

The worker reads it itself: every 500 ms, up to 200 events, with `FOR UPDATE SKIP LOCKED`, so that several workers share the work. Sending and deleting happen in one
transaction. The alternative was Debezium, which reads the log of the database.

## Consequences

- No further system. About 130 lines (`OutboxRelay`).
- An event leaves up to half a second later. Nobody notices that here.
- A crash can send an event twice, never lose one. The worker and the audit log ignore what they already know, and the chaos tests found nothing lost and nothing doubled there. The notification
  service remembers nothing: a mail or a Slack message can come twice.
- The metric `finops_outbox_pending` shows a backlog, and an alert watches it.
- A topic that is missing or broken holds back only its own events. At first it held back all of them, see the [chaos report](../chaos-report.md).
- An event above 1 MB does not fit into Kafka and stays in the outbox for ever. The alert `OutboxBacklog` only looks at the number of events, so nobody notices a single one.
- The order is kept only as long as nothing fails: after an error, later events overtake the failed one.

## What speaks against it

Debezium is faster and asks the database nothing. It also catches changes made by other programs. But it needs Kafka Connect and a replication slot. While the
connector is down, the slot keeps the log of the database, by default without a limit, until the disk is full. For a few events per upload that is a bad trade.

## What would change our mind

More than some thousand events per second, a need for delays below 100 ms, or a second system that wants to see every change of the tables. The table can stay as it is then;
Debezium has a ready-made reader for outbox tables.

Sources: [PostgreSQL: max_slot_wal_keep_size](https://www.postgresql.org/docs/17/runtime-config-replication.html#GUC-MAX-SLOT-WAL-KEEP-SIZE),
[Debezium: disk space of the log](https://debezium.io/documentation/reference/stable/connectors/postgresql.html#postgresql-wal-disk-space),
[Revisiting the outbox pattern (Gunnar Morling)](https://www.morling.dev/blog/revisiting-the-outbox-pattern/),
[When polling beats CDC](https://dev.to/gabrielanhaia/outbox-pattern-when-cdc-beats-polling-when-polling-beats-cdc-4dj4)
