# ADR-0005: Reliable incident detection and alerting

- **Status:** Accepted
- **Date:** 2026-12-14

## Context

M2 turns probe results into incidents and alerts. Events between modules are delivered at-least-once and processed asynchronously, possibly concurrently and out of order, possibly on two replicas. The failure modes that matter:

| Risk | Consequence |
|---|---|
| A transient blip opens an incident | Alert fatigue |
| Redelivered or reordered events | Duplicate or "zombie" incidents (opened after recovery) |
| Two handlers for the same monitor at once | Two open incidents |
| Monitor deleted while failing | Incident that never resolves |
| Chat API down or rate limiting | Lost alert, or a retry storm |
| Event redelivered after a successful send | Duplicate page |

## Decisions

1. **Healthy probes publish nothing.** `probing` keeps per-target health state and publishes `ProbeFailed` for each failure (with run length and start time) and `ProbeRecovered` only on the DOWN → UP transition. In steady state the outbox is nearly empty.

2. **Threshold before paging.** An incident opens after `pulse.incidents.failure-threshold` consecutive failures (default 3). `startedAt` is the first failure, not the threshold time, so downtime is reported honestly.

3. **Order by observation time, serialize per monitor.** `incident_monitor_state.last_observed_at` stores the newest probe time applied per monitor. Each handler starts with an upsert that both locks the monitor's row and rejects anything not newer. Redelivered and reordered events become no-ops, handlers for the same monitor run one at a time, and different monitors still run in parallel.

4. **Invariants in the database.** A partial unique index (`WHERE resolved_at IS NULL`) allows at most one open incident per monitor, even if the code is wrong.

5. **Deletion closes silently and blocks late events.** On `MonitorDeleted`, the open incident resolves as `MONITOR_DELETED` without an alert, and `last_observed_at` is set to `'infinity'`, so a failure published just before the deletion cannot reopen it.

6. **Delivery table for notifications.** There is one `notification_delivery` row per (incident, transition, channel):
   - *dedupe*: a `SENT` row is never sent again;
   - *claim with lease*: only the worker whose `UPDATE … WHERE status = 'PENDING' AND next_attempt_at <= now` succeeds sends, and a crashed worker's lease expires;
   - *backoff*: exponential (5 s doubling to 10 min) and at least Telegram's `retry_after`;
   - *give up*: after 12 attempts, or immediately on a permanent 4xx (bad token, unknown chat).

   The listener is not transactional, so no DB connection is held during the HTTP call. If a channel is not done, the listener throws, the publication is marked failed, and a scheduled job resubmits failed publications.

## Consequences

- ✅ Each of the risks above is covered by an integration test (`IncidentServiceIT`, `DeliveryServiceIT`, `IncidentFlowIT`), including 8 concurrent handlers opening exactly one incident and 4 concurrent workers sending exactly one message.
- ⚠️ **Residual duplicate window:** if the process dies after Telegram accepted a message but before it is marked `SENT`, the lease expires and the alert is sent again. Chat APIs have no idempotency key, so a rare duplicate is preferred over a lost alert.
- ⚠️ **Clock skew:** observation times come from the probing replica's clock. Probes of one monitor are ≥ 10 s apart, so skew below that is harmless; NTP keeps it far lower.
- ⚠️ A disabled monitor keeps its open incident until it is re-enabled and recovers. This is acceptable for now and could be revisited with the status page.
