# ADR-0004: Claim probes with `FOR UPDATE SKIP LOCKED` instead of a scheduler lock

- **Status:** Accepted
- **Date:** 2026-12-07
- **Supersedes:** the "ShedLock for probe scheduling" idea in the initial plan

## Context

Pulse runs two replicas. Each due monitor must be probed by exactly one replica per interval: probing twice doubles traffic to the target and duplicates results; probing zero times creates gaps in uptime data.

The first idea was ShedLock: one replica holds a lock and runs the whole scheduler. That is simple, but the lock holder does all the work, so adding replicas adds no probing capacity, and a stalled holder pauses probing until the lock expires.

## Decision

Keep a per-monitor schedule in `probe_target.next_probe_at`. Every replica's scheduler runs a single statement that **claims and reschedules** due rows:

```sql
WITH due AS (
  SELECT monitor_id FROM probe_target
  WHERE enabled AND NOT deleted AND next_probe_at <= :now
  ORDER BY next_probe_at LIMIT :limit
  FOR UPDATE SKIP LOCKED
)
UPDATE probe_target t SET next_probe_at = :now + interval
FROM due WHERE t.monitor_id = due.monitor_id
RETURNING ...
```

`SKIP LOCKED` makes concurrent claimers skip rows another transaction has locked instead of waiting, so replicas split the work without coordination. Each replica claims at most as many rows as it has free probe slots (semaphore), leaving the rest in the database for other replicas.

## Consequences

- ✅ Work is shared: capacity grows with replicas, and no leader election or lock table is needed.
- ✅ Tested: `ProbeTargetRepositoryIT.concurrentClaimersNeverReceiveTheSameTarget` runs 8 concurrent claimers over 500 targets and asserts each target is claimed exactly once.
- ⚠️ At-most-once per interval: a replica that crashes after claiming skips those probes until the next interval. Acceptable for monitoring; a single missed sample does not open an incident.
- ⚠️ The schedule drifts slightly (`next = now + interval`, not `previous + interval`). This is deliberate: after downtime, monitors do not fire a burst of catch-up probes.
- ℹ️ ShedLock remains an option for future *singleton* jobs (e.g., retention cleanup), where exactly one runner is the point.
