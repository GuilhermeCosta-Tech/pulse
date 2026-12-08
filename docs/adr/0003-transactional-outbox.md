# ADR-0003: Transactional outbox for cross-module events and notifications

- **Status:** Accepted
- **Date:** 2026-12-07

## Context

When an incident opens, the database change and the outgoing alert must not diverge. Sending the alert inside the transaction risks alerting about a rolled-back change; sending it after commit risks losing it if the process crashes in between.

## Decision

Use the **Spring Modulith event publication registry** (JDBC) as a transactional outbox:

- domain events are written to `event_publication` in the same transaction as the state change;
- listeners run after commit (`@ApplicationModuleListener`) and mark the publication complete on success;
- incomplete publications are resubmitted on startup and by a scheduled retry with backoff;
- notification delivery uses an **idempotency key** (`incidentId + transition`) so retries never produce duplicate alerts.

## Consequences

- ✅ At-least-once delivery without a message broker.
- ✅ No Kafka/RabbitMQ to operate on a single small node.
- ⚠️ Consumers must be idempotent (at-least-once, not exactly-once).
- ⚠️ The `event_publication` table needs housekeeping of completed entries.
