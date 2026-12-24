# 7. Kafka and Temporal together

**Status:** Accepted 2026-12-23

## Context

Both can move work from one service to another. Running two such systems has to be worth it.

## Decision

Each does what the other is bad at:

- **Kafka tells others that something happened.** One event has several readers: the audit log, the browser, mail and Slack. They do not know each other, and a new one needs no change
  in the worker.
- **Temporal remembers how far something is.** Repeat a step, wait three days for a decision, send a reminder.

A workflow is started by a message, not directly. The change in the database and the message are stored in one transaction
([record 8](0008-polling-outbox.md)), so there is no run without a workflow. Each workflow has a fixed id (`run-<id>`), so a message that
arrives twice starts nothing twice.

## Consequences

- When Temporal or the worker is down, new work waits in Kafka.
- The audit service and the notification service only need Kafka.
- Two systems to run, update and watch. In the local cluster they are a good part of the memory.
- To follow one upload you have to look at both. One trace runs through all of it, which makes up for that.

## What speaks against it

At today's volume one of them would do. PostgreSQL can be a queue, and Temporal could call the audit service as a step of the workflow. The project also has
a second purpose, which is to show both at work. A small product with one team should start with less.

## What would change our mind

If the events had only one reader left, we would drop Kafka. If no process had to wait any more, we would drop Temporal.

Sources: [Temporal: Kafka and Temporal](https://temporal.io/blog/city-of-systems-temporal-kafka-nexus),
[Durable execution and Kafka (Kai Wähner)](https://www.kai-waehner.de/blog/2025/06/05/the-rise-of-the-durable-execution-engine-temporal-restate-in-an-event-driven-architecture-apache-kafka/),
[Workflow engines and event brokers (Confluent)](https://www.confluent.io/events/current/2023/workflow-engines-and-event-streaming-brokers-can-they-work-together)
