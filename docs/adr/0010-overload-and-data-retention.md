# ADR-0010: Page traffic must not affect probing, and data must stay bounded

- **Status:** Accepted
- **Date:** 2026-12-27
- **Amends:** ADR-0006

## Context

The first run of `load/pulse.js` (1,000 monitors probed every 10 s, 200 page requests/s) failed badly. The status *data* was cached, but the 2.2 MB page was rendered on every request. Rendering used all CPU, and probing in the same process almost stopped: public traffic could blind the monitoring.

| | Before | After |
|---|---|---|
| Page latency, p95 | 13.98 s | 4 ms |
| Probes per second (target ~100) | 1.7 | 97.8 |
| Probes started within 5 s | 0 % | 100 % |

Measured on a 16-core Windows laptop, with load generator, application and an embedded PostgreSQL (`fsync` off) on the same machine. The comparison is meaningful; the absolute numbers do not predict the ARM VM.

## Decisions

- **Cache the rendered bytes.** Page, fragment and JSON are rendered and gzipped once per TTL. A request is a memory copy.
- **Never wait, never fail while something can be shown.** One visitor refreshes; the others get the previous snapshot. If the database is down, the last snapshot keeps being served, with its real timestamp.
- **Retention.** Raw results are kept 7 days and hourly rollups 100 days, deleted hourly in batches with `SKIP LOCKED`, so replicas need no coordination.
- **A BRIN index instead of partitions.** Results arrive in time order, so a tiny BRIN index finds old rows. Partitioning is more machinery than this volume needs.

## Consequences

- ✅ `DatabaseOutageIT` cuts the database connection of a running application: the page stays up and probing resumes by itself.
- ⚠️ Probes during a database outage are lost, not queued.
- ⚠️ A replica that starts during an outage has nothing to serve and fails until the database is back.
