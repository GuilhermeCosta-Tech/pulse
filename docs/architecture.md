# Architecture

## Goals and constraints

- **Portfolio-grade**: demonstrate sound backend and platform engineering decisions.
- **$0/month**: every component must fit a free tier with no expiry.
- **Lean**: one deployable, one database. Add moving parts only when a measured need appears.

## Context

```mermaid
flowchart LR
  Admin[Administrator - HTTP Basic] --> Pulse
  Visitor[Public visitor] --> Pulse
  Pulse[Pulse] -->|HTTP probes| Targets[Monitored endpoints]
  Pulse -->|alerts| Chat[Telegram / Discord]
  Pulse -->|metrics| Grafana[Grafana Cloud]
```

## Modules

Pulse is a **modular monolith**. Modules live in separate top-level packages under `dev.guilhermecosta.pulse` and may only talk to each other through published APIs and domain events. Boundaries are verified by a test (`ApplicationModules.verify()`).

| Module | Owns | Publishes | Consumes |
|---|---|---|---|
| `monitors` | `monitor` | `MonitorUpserted`, `MonitorDeleted` | — |
| `probing` | `probe_target` (read model, schedule, health state), `check_result`, `check_rollup_hourly` | `ProbeFailed` (every failure), `ProbeRecovered` (DOWN → UP only); query API `ProbingStatistics` | `MonitorUpserted`, `MonitorDeleted` |
| `incidents` | `incident`, `incident_monitor_state` | `IncidentOpened`, `IncidentResolved`; query API `IncidentHistory` | `ProbeFailed`, `ProbeRecovered`, `MonitorDeleted` |
| `notifications` | `notification_delivery` | — | `IncidentOpened`, `IncidentResolved` |
| `statuspage` | nothing (cached read model) | — | `ProbingStatistics`, `IncidentHistory` |

Events are persisted in the Spring Modulith event publication registry within the same transaction as the state change. This acts as a **transactional outbox**:
- after a crash, incomplete publications are resubmitted on restart;
- if a listener fails, a scheduled job (`FailedEventResubmitter`) resubmits the failed publication;
- completed publications are deleted, so the table only holds in-flight work.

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
  participant P as probing
  participant I as incidents
  participant N as notifications
  participant D as notification_delivery
  participant C as Telegram

  P->>P: probe fails (3rd in a row)
  P-->>I: ProbeFailed(consecutive=3, failingSince) via outbox
  I->>I: lock monitor row, reject if not newer than last observation
  I->>I: insert incident (unique: one open per monitor)
  I-->>N: IncidentOpened via outbox
  N->>D: claim delivery (PENDING & due → SENDING, lease)
  N->>C: sendMessage
  C-->>N: 500
  N->>D: PENDING, next attempt in 5 s (exponential backoff)
  N--xN: throw → publication FAILED
  Note over N: FailedEventResubmitter re-dispatches later
  N->>D: claim again (backoff elapsed)
  N->>C: sendMessage
  C-->>N: 200
  N->>D: SENT (never sent again, even if redelivered)
```

Details and residual risks are in [ADR-0005](adr/0005-reliable-incident-alerting.md).

## Access

Everything is private except the status page, its assets and the health probes. One administrator signs in with HTTP Basic, without server-side sessions ([ADR-0009](adr/0009-admin-authentication.md)).

## Status page

`GET /` (HTML) and `GET /api/status` (JSON) serve the same snapshot. It is assembled by a pure function from the `probing` and `incidents` query APIs and rendered once per 15 s, so neither database nor CPU load depends on page traffic ([ADR-0010](adr/0010-overload-and-data-retention.md)). If the database is down, the last snapshot is served.

| Metric | Source |
|---|---|
| Current status | `probe_target` health + open incidents (Outage › Degraded › Operational › Pending) |
| 24 h / 30-day availability, daily bars, error budget | `check_rollup_hourly`, upserted in the probe transaction |
| p95 latency (24 h) | `percentile_cont` over raw successful results (percentiles cannot be merged from rollups) |

Only monitor names are public; URLs never appear. The page has no third-party or inline code, which allows a strict CSP. See [ADR-0006](adr/0006-status-page-read-model.md).

## Data model

| Table | Owner | Notes |
|---|---|---|
| `monitor` | monitors | URL, method, expected status, interval, timeout, enabled; optimistic locking via `version` |
| `probe_target` | probing | Event-fed copy of monitors + `next_probe_at` + health state (consecutive failures, failing since); tombstones for deleted monitors |
| `check_result` | probing | One row per probe, kept 7 days |
| `check_rollup_hourly` | probing | Probes, successes and latency sum per monitor per UTC hour, kept 100 days; long-window availability |
| `incident` | incidents | `OPEN` → `RESOLVED` (`RECOVERED` / `MONITOR_DELETED`); partial unique index = at most one open per monitor |
| `incident_monitor_state` | incidents | Newest observation applied per monitor; discards stale events, serializes handlers |
| `notification_delivery` | notifications | Per (incident, transition, channel): status, attempts, backoff, lease |
| `event_publication` | platform | Spring Modulith outbox |

Migrations live in `app/src/main/resources/db/migration`, one file per owning module.

## Delivery pipeline

```mermaid
flowchart LR
  PR[Pull request] --> V[verify: unit + integration tests]
  V --> I[image: Jib build → smoke test → Trivy]
  I -->|merge to main| P[publish: multi-arch push to GHCR]
  P --> S[cosign keyless sign + SBOM attestation]
  S -.-> A[ArgoCD deploys by immutable tag]
```

See [ADR-0007](adr/0007-container-image.md).

## Deployment

```
deploy/
├── base/                 # app: Deployment (2 replicas), Service, PDB, NetworkPolicies, restricted namespace
└── overlays/
    ├── local/            # pulse:local image + Postgres StatefulSet (Docker Hub) with the CloudNativePG contract
    └── prod/             # ghcr.io image by sha tag + CloudNativePG Cluster with backups + Ingress/TLS
```

The app depends on a **database contract**, not on a database implementation:
- Service `pulse-db-rw`;
- Secret `pulse-db-app` (`host`, `dbname`, `username`, `password`);
- pod label `cnpg.io/cluster=pulse-db`.

CloudNativePG provides exactly this in production; locally, a StatefulSet mimics it. See [ADR-0008](adr/0008-kubernetes-deployment.md).

`deploy/argocd` holds the ArgoCD applications, `deploy/monitoring` the dashboard and alert rules, `infra/terraform` the server. How to deploy, release and recover: [operations.md](operations.md).

For the free demo, `compose.demo.yaml` runs the same image behind a Cloudflare tunnel ([ADR-0011](adr/0011-free-live-demo.md)).

Target (not applied): a single-node k3s cluster on an Oracle Cloud Always Free ARM VM (4 OCPU / 24 GB), provisioned with Terraform. Platform add-ons (cert-manager, CloudNativePG, optionally Grafana Alloy) and the app are reconciled by ArgoCD from `deploy/`.

See the [ADRs](adr/) for the reasoning behind each choice.
