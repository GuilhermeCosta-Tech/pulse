# ADR-0006: Status page as a cached read model over hourly rollups

- **Status:** Accepted
- **Date:** 2026-12-14

## Context

The public status page shows, per monitor: current status, 24 h and 30-day availability, p95 latency, error budget, and 30 daily bars, plus recent incidents. Three constraints shape it:

1. **Cost of long windows.** One monitor probed every 30 s produces ~86k results in 30 days. Aggregating raw results for every monitor on every page view does not scale, and it would also block raw-data retention (planned in M7).
2. **Unbounded public traffic.** Visitor count is outside our control, so the database must not scale with it.
3. **Module boundaries.** The page needs data owned by `probing` and `incidents`.

## Decisions

- **Hourly rollups, written with each probe.** `check_rollup_hourly(monitor_id, hour, checks, up_checks, latency_sum_ms)` is upserted in the same transaction as the result. It is always consistent, needs no batch job, and a 30-day window is at most 720 rows per monitor. A migration backfills existing data.
- **p95 from raw data, short window only.** Percentiles cannot be merged from rollups, so p95 uses `percentile_cont` over the last 24 h of successful probes. If this becomes costly (to be measured in M7), the next step is per-hour latency histograms.
- **Sample-based availability.** Availability is successful probes divided by probes. Monitors are probed at a fixed interval, so this matches time-based availability.
- **Error budget.** The SLO (default 99.9% over 30 days) allows `(1 − SLO) × checks` failures. Remaining budget = `1 − failures / allowed`, shown as "x% left" or "exhausted".
- **Composite status.** An open incident → *Outage*; failures below the incident threshold → *Degraded*; no probe yet → *Pending*. This combination is why the page lives in its own module instead of inside `probing`.
- **Query APIs, not shared tables.** `probing` exposes `ProbingStatistics` and `incidents` exposes `IncidentHistory`, both interfaces with internal JDBC implementations. `statuspage` owns no tables. Assembly is a pure function (`StatusAssembler`), unit-tested without a database.
- **Two cache layers.** The snapshot is computed at most once per TTL (default 15 s) per replica, and a lock lets one request refresh while concurrent requests wait. `Cache-Control: public, max-age=15` lets browsers and CDNs absorb the rest.
- **Public data minimization.** Only monitor names are shown; URLs may point to internal systems and never leave the API. Names are HTML-escaped by Thymeleaf.
- **No htmx.** The plan called for htmx. Auto-refresh needs only ~15 lines of same-origin JS, so the page loads no third-party script and the CSP can forbid inline code (`script-src 'self'; style-src 'self'`).

## Consequences

- ✅ Page cost is independent of traffic and grows only with the number of monitors.
- ✅ Raw results can be partitioned and expired later without losing long-term availability.
- ⚠️ The 24 h availability uses hour buckets, so the window spans 24–25 h. This is acceptable for a status page.
- ⚠️ Rollups are written in the probe transaction, which adds one upsert per probe. To be measured under load in M7.
- ⚠️ Data can be up to one TTL stale (15 s). This is fine for humans, but should be documented for API consumers.
