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
| `monitors` | `monitor` | `MonitorChanged` | — |
| `probing` | `check_result`, scheduling | `ProbeFailed`, `ProbeRecovered` | `MonitorChanged` |
| `incidents` | `incident` | `IncidentOpened`, `IncidentResolved` | `ProbeFailed`, `ProbeRecovered` |
| `notifications` | delivery attempts | — | `IncidentOpened`, `IncidentResolved` |
| `statuspage` | read models / queries | — | reads via module APIs |

Events are persisted in the Spring Modulith event publication registry within the same transaction as the state change. This acts as a **transactional outbox**: if the app crashes after commit, incomplete publications are retried on restart.

## Incident flow

```mermaid
sequenceDiagram
  participant S as Scheduler (ShedLock)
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

## Data model (initial)

| Table | Notes |
|---|---|
| `monitor` | URL, method, expected status, interval, timeout, enabled |
| `check_result` | Partitioned by day; 30-day retention via a scheduled job |
| `incident` | `OPEN` → `RESOLVED`; one open incident per monitor at most |
| `event_publication` | Spring Modulith outbox |
| `shedlock` | Distributed scheduler lock |

## Deployment

A single-node k3s cluster on an Oracle Cloud Always Free ARM VM (4 OCPU / 24 GB), provisioned with Terraform. Platform add-ons (cert-manager, CloudNativePG, Sealed Secrets, Grafana Alloy) and the app itself are reconciled by ArgoCD from the `deploy/` directory.

See the [ADRs](adr/) for the reasoning behind each choice.
