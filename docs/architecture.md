# Architecture

## Goals and constraints

- **Portfolio-grade**: demonstrate sound backend and platform engineering decisions.
- **$0/month**: every component must fit a free tier with no expiry.
- **Lean**: one deployable, one database. Add moving parts only when a measured need appears.

## Context

```mermaid
flowchart LR
  Admin[Admin - GitHub OAuth] --> Pulse
  Visitor[Public visitor] --> Pulse
  Pulse[Pulse] -->|HTTP probes| Targets[Monitored endpoints]
  Pulse -->|alerts| Chat[Telegram / Discord]
  Pulse -->|OTLP| Grafana[Grafana Cloud]
```

## Modules

Pulse is a **modular monolith**. Modules live in separate top-level packages under `dev.guilhermecosta.pulse` and may only talk to each other through published APIs and domain events. Boundaries are verified by a test (`ApplicationModules.verify()`).

| Module | Owns | Publishes | Consumes |
|---|---|---|---|
| `monitors` | `monitor` | `MonitorUpserted`, `MonitorDeleted` | — |
| `probing` | `probe_target` (read model + schedule), `check_result` | `ProbeFailed`, `ProbeRecovered` *(M2)* | `MonitorUpserted`, `MonitorDeleted` |
| `incidents` | `incident` | `IncidentOpened`, `IncidentResolved` | `ProbeFailed`, `ProbeRecovered` |
| `notifications` | delivery attempts | — | `IncidentOpened`, `IncidentResolved` |
| `statuspage` | read models / queries | — | reads via module APIs |

Events are persisted in the Spring Modulith event publication registry within the same transaction as the state change. This acts as a **transactional outbox**: if the app crashes after commit, incomplete publications are retried on restart.

Delivery is therefore *at-least-once*, so consumers are idempotent. For example, `MonitorUpserted` and `MonitorDeleted` carry the monitor's aggregate `version`, and `probing` applies an event only if its version is newer than what it already has. Redelivered or reordered events are no-ops, and deletes leave a tombstone so a late upsert cannot resurrect a monitor.

## Probing

```mermaid
sequenceDiagram
  participant R1 as Replica 1 scheduler
  participant R2 as Replica 2 scheduler
  participant DB as probe_target
  participant VT as Virtual threads
  participant T as Target endpoint

  par every tick (1s)
    R1->>DB: claim due rows (FOR UPDATE SKIP LOCKED) + reschedule
    R2->>DB: claim due rows (skips rows locked by R1)
  end
  DB-->>R1: targets A, B
  DB-->>R2: targets C
  R1->>VT: probe A, probe B (bounded by semaphore)
  VT->>T: HTTP request (timeout, no redirects, SSRF check)
  VT->>DB: insert check_result
```

- **Claiming:** a single SQL statement claims and reschedules due targets. `SKIP LOCKED` lets replicas share work without a leader or lock table ([ADR-0004](adr/0004-skip-locked-probe-claiming.md)).
- **Execution:** each probe runs on its own virtual thread. A semaphore caps in-flight probes per replica, and the scheduler claims only as many targets as it has free slots.
- **SSRF protection:** monitored URLs are user input. Before each request the host is resolved, and loopback, private, link-local (incl. the cloud metadata endpoint `169.254.169.254`), CGNAT, unique-local and IPv4-mapped equivalents are refused. Redirects are not followed, because they could bypass the check. URLs with embedded credentials are rejected at the API. *Known gap:* DNS rebinding between the check and the connection.

## Incident flow

```mermaid
sequenceDiagram
  participant S as Scheduler
  participant P as probing
  participant T as Target endpoint
  participant I as incidents
  participant N as notifications
  participant C as Telegram

  S->>P: tick (due monitors)
  P->>T: HTTP request (virtual thread, timeout)
  T-->>P: 500 / timeout
  P->>P: store check_result
  P-->>I: ProbeFailed (persisted event)
  I->>I: consecutive failures >= threshold?
  I-->>N: IncidentOpened (persisted event)
  N->>C: send alert (idempotency key = incident id + transition)
  C-->>N: 200 OK
  N->>N: mark publication complete
```

## Data model

| Table | Owner | Notes |
|---|---|---|
| `monitor` | monitors | URL, method, expected status, interval, timeout, enabled; optimistic locking via `version` |
| `probe_target` | probing | Event-fed copy of monitors + `next_probe_at`; tombstones for deleted monitors |
| `check_result` | probing | One row per probe. *Planned:* daily partitions + 30-day retention once load tests justify it (M7) |
| `incident` | incidents | *(M2)* `OPEN` → `RESOLVED`; at most one open incident per monitor |
| `event_publication` | platform | Spring Modulith outbox |

Migrations live in `app/src/main/resources/db/migration`, one file per owning module.

## Deployment

A single-node k3s cluster on an Oracle Cloud Always Free ARM VM (4 OCPU / 24 GB), provisioned with Terraform. Platform add-ons (cert-manager, CloudNativePG, Sealed Secrets, Grafana Alloy) and the app itself are reconciled by ArgoCD from the `deploy/` directory.

See the [ADRs](adr/) for the reasoning behind each choice.
