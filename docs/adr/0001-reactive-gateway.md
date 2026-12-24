# 1. The gateway is reactive

**Status:** Accepted 2026-03-04. The first reason is gone, see below.

## Context

In the first version every uploaded file passed through the gateway. With one thread per request, slow uploads would have used up the threads.

## Decision

The gateway runs on Spring WebFlux and Netty: a few threads serve all connections, and nothing in it may block.

## Consequences

- Spring Cloud Gateway forwards requests and WebSocket connections, without code of our own.
- It must not use JDBC or JPA. It has no database; it keeps its counters and open uploads in Redis.
- Reactive code is harder to read and to debug, and a trace gets lost on a change of threads unless one takes care of it.

## What speaks against it

Since [record 5](0005-presigned-urls.md) no file passes through the gateway any more, so the reason above is gone. Java 21 has virtual threads, and Spring
Cloud Gateway also exists for the classic, blocking stack. Built today, it would probably be that one.

## What would change our mind

A need for real logic in the gateway, for example a database. Without it, a rewrite would cost work and gain nothing that is measured.

Sources: [Spring: WebFlux overview](https://docs.spring.io/spring-framework/reference/web/webflux/new-framework.html),
[Spring Cloud Gateway](https://docs.spring.io/spring-cloud-gateway/reference/)
