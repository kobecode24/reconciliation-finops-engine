# 2. Files go to the object storage, Kafka only carries their key

**Status:** Accepted 2026-03-04

## Context

A bank statement can have 50 MB. Kafka refuses messages above 1 MB by default, and large ones cost all its consumers memory.

## Decision

The file goes to the object storage. Kafka gets a small message with its key, the tenant and the uploader (*claim check*).

## Consequences

- Messages stay below a few kilobytes, whatever the size of the file.
- The original file is kept, so an import can be repeated.
- An upload has two steps, and either can fail. The browser therefore confirms the upload, and the gateway checks that the file is there before it sends the message.
- Files whose upload was never confirmed stay in the storage. Nothing removes them yet.

## What speaks against it

Two systems have to work for one upload instead of one.

## What would change our mind

Nothing that we expect. If all sources sent single transactions instead of files, they would fit into Kafka directly.

Sources: [Claim check (Azure Architecture Center)](https://learn.microsoft.com/en-us/azure/architecture/patterns/claim-check),
[Enterprise Integration Patterns](https://www.enterpriseintegrationpatterns.com/patterns/messaging/StoreInLibrary.html),
[Kafka: message.max.bytes](https://kafka.apache.org/documentation/#brokerconfigs_message.max.bytes)
