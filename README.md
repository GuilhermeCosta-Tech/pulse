# Pulse

> Uptime and API health monitoring with a public status page — built as a lean, production-grade Java system, deployed to a real Kubernetes in CI and demoed live for **$0/month**.

Pulse probes HTTP endpoints on a schedule, tracks uptime, p95 latency and SLO error budgets, opens incidents after consecutive failures (with flap protection), and alerts via Telegram/Discord.

**Status:** feature-complete, with a [free live demo](#free-live-demo). The cloud deployment is written and validated but not applied — see [ADR-0011](docs/adr/0011-free-live-demo.md).

## Why this project

This is a portfolio project focused on *engineering decisions*, not feature count:

- **Modular monolith** with enforced module boundaries (Spring Modulith) instead of premature microservices.
- **Reliable side effects** through a transactional outbox, idempotent consumers, and deduplicated notifications retried with exponential backoff.
- **Concurrency** with Java 21 virtual threads, and work sharing across replicas via `FOR UPDATE SKIP LOCKED` instead of a global lock.
- **Security by default**: SSRF protection for user-supplied URLs (blocks private ranges and the cloud metadata endpoint), and a public page with a strict CSP that never exposes monitored URLs.
- **Read models that scale with data, not traffic**: hourly rollups for long-window availability and a cached status snapshot.
- **A secure supply chain**: reproducible multi-arch images, smoke-tested under production constraints, scanned, signed keyless and shipped with an SBOM.
- **Kubernetes done right and proven**: restricted Pod Security, zero-downtime rollouts verified under traffic, and NetworkPolicies as a second SSRF layer, tested with a control group on every PR.
- **Infrastructure as code**: k3s on Oracle Cloud, GitOps with ArgoCD, Terraform, TLS and backups (designed and validated, not applied), plus metrics and tested alert rules.

Each significant choice is recorded as an [Architecture Decision Record](docs/adr/).

## Architecture

The production design:

```mermaid
flowchart LR
  subgraph Internet
    U[User] -->|HTTPS| DNS[DuckDNS + Let's Encrypt]
    TG[Telegram / Discord]
    EXT[Monitored endpoints]
  end
  subgraph OCI["Oracle Cloud Always Free — ARM VM 4 OCPU / 24 GB"]
    subgraph K3S["k3s"]
      TR[Traefik Ingress + cert-manager] --> APP
      subgraph APP["pulse (Spring Boot / Java 21) x2 replicas"]
        M1[monitors] -->|MonitorUpserted / MonitorDeleted| M2[probing]
        M2 -->|ProbeFailed / ProbeRecovered| M3[incidents]
        M3 -->|IncidentOpened / Resolved| M4[notifications]
        M5[statuspage + API]
      end
      APP --> PG[(Postgres via CloudNativePG)]
      ARGO[ArgoCD] -.sync.-> APP
      ALLOY[Grafana Alloy] -.metrics.-> GC
    end
    OS[(Object Storage — backups + Terraform state)]
    PG -.backup.-> OS
  end
  M2 -->|probes on virtual threads| EXT
  M4 --> TG
  GH[GitHub Actions → GHCR arm64] -.image.-> ARGO
  GC[Grafana Cloud Free]
```

More detail in [docs/architecture.md](docs/architecture.md).

## Running locally

**With only Java 21** (the database is thrown away when you stop it):

```bash
cd app
export PULSE_ADMIN_PASSWORD=choose-12-or-more-characters    # PowerShell: $env:PULSE_ADMIN_PASSWORD = "..."
./mvnw spring-boot:test-run                                 # Windows: .\mvnw.cmd spring-boot:test-run
```

**With Docker** (data is kept):

```bash
docker compose up -d                 # PostgreSQL on localhost:5432
cd app && ./mvnw spring-boot:run
```

| Open | What |
|---|---|
| http://localhost:8080 | Public status page |
| http://localhost:8080/admin | Add, edit, pause and delete monitors. User `admin`; without `PULSE_ADMIN_PASSWORD`, look for the generated password in the log |

New to the code? Start with the [guided tour](docs/guide.md).

To probe services on your own machine (e.g. `http://localhost:3000`), start with `PULSE_PROBING_ALLOW_PRIVATE_TARGETS=true`. Never enable this in a deployed environment.

### Free live demo

Runs the published image on your computer and gives it a public HTTPS address through a Cloudflare tunnel. Setup: [docs/operations.md](docs/operations.md#free-live-demo).

```bash
docker compose -f compose.demo.yaml --profile public up -d
docker compose -f compose.demo.yaml logs tunnel     # shows the https://....trycloudflare.com address
```

### Telegram and Discord alerts

Without configuration, alerts are written to the log. For Discord, create a webhook in the channel's settings and set `PULSE_NOTIFICATIONS_DISCORD_WEBHOOK_URL`. To send them to Telegram, create a bot with [@BotFather](https://t.me/BotFather), add it to a chat, and set:

```bash
export PULSE_NOTIFICATIONS_TELEGRAM_BOT_TOKEN=...   # from BotFather; keep it out of git
export PULSE_NOTIFICATIONS_TELEGRAM_CHAT_ID=...     # the chat's numeric id
```

An incident opens after 3 consecutive failed probes (`PULSE_INCIDENTS_FAILURE_THRESHOLD`) and resolves on the first success.

### API

Everything except the status page and health checks needs the administrator's credentials.

```bash
AUTH="admin:$PULSE_ADMIN_PASSWORD"

# Create a monitor (defaults: GET, expect 200, every 60 s, 5 s timeout)
curl -s -u "$AUTH" -X POST localhost:8080/api/monitors -H 'Content-Type: application/json' \
  -d '{"name": "GitHub", "url": "https://github.com"}'

# Latest probe results (newest first)
curl -s -u "$AUTH" 'localhost:8080/api/monitors/<id>/checks?limit=5'
```

| Method | Path | Notes |
|---|---|---|
| `POST` | `/api/monitors` | `201` + `Location`; validation errors as RFC 9457 problem details listing each field |
| `GET` | `/api/monitors`, `/api/monitors/{id}` | |
| `PUT` | `/api/monitors/{id}` | Full replace; requires the current `version` (`409` on concurrent modification) |
| `DELETE` | `/api/monitors/{id}` | `204` |
| `GET` | `/api/monitors/{id}/checks?limit=50` | Outcome `UP`/`DOWN`, failure reason, status code, latency |
| `GET` | `/api/incidents?open=true&monitorId=&limit=50` | Newest first; status, start/open/resolve times, cause |
| `GET` | `/` and `/api/status` | Public status page (HTML) and the same snapshot as JSON; cached 15 s; no URLs exposed; no login |

Health and metrics: `/actuator/health`, `/actuator/prometheus`, `/actuator/modulith`. Objectives, dashboard and alert rules: [docs/slo.md](docs/slo.md).

### Container image

The image is built with [Jib](https://github.com/GoogleContainerTools/jib), with no Dockerfile. It uses a distroless Java 21 base, runs as a non-root user, and is multi-arch (arm64 + amd64).

```bash
cd app
./mvnw -DskipTests package jib:dockerBuild -Djib.from.platforms=linux/arm64 -Djib.to.image=pulse:local
../scripts/smoke-test.sh pulse:local   # read-only rootfs, no capabilities, 512 MiB, graceful SIGTERM
```

Every merge to `main` publishes `ghcr.io/guilhermecosta-tech/pulse:sha-<commit>` to GHCR. Each image is signed with cosign (keyless) and carries a CycloneDX SBOM attestation. To verify the signature:

```bash
cosign verify ghcr.io/guilhermecosta-tech/pulse:main \
  --certificate-identity-regexp '^https://github.com/GuilhermeCosta-Tech/pulse/' \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
```

### Kubernetes (local)

The manifests live in `deploy/` (Kustomize). The `local` overlay runs on any local k3s (e.g. `colima start --kubernetes`):

```bash
scripts/local-cluster.sh up     # build image, create DB secret, deploy (2 replicas + Postgres)
scripts/local-cluster.sh test   # API/page, zero-downtime rollout under traffic, NetworkPolicy egress checks
kubectl --context colima -n pulse port-forward svc/pulse 8080:80   # open http://localhost:8080
scripts/local-cluster.sh down
```

Pods run under the `restricted` Pod Security Standard. A NetworkPolicy keeps the app away from private networks and the cloud metadata endpoint. CI runs the same deploy-and-test on k3d for every PR.

### Tests

```bash
cd app && ./mvnw verify   # unit + integration tests (PostgreSQL via Testcontainers, HTTP stubs via WireMock)
```

Without Docker, the tests use native PostgreSQL 18 binaries that Maven downloads.

Highlights:
- **Module boundaries:** verified by a test.
- **Probe claiming:** concurrent claimers never receive the same target.
- **Event handling:** stale or reordered events are ignored, and 8 concurrent handlers open exactly one incident.
- **Notifications:** 4 concurrent workers send exactly one alert. Alerts are retried with backoff, honour `retry_after`, and are abandoned on permanent errors. The bot token never appears in error messages.
- **End-to-end flow:** a failing monitor pages once even when Telegram fails the first call, and its recovery is announced.
- **Status page:** the status logic is a pure function with unit tests (error budget math, status precedence, day grading). The rendered page escapes markup in names, never contains monitored URLs, and is served with a strict CSP.
- **Security:** everything is private unless listed as public, and another website cannot act with the administrator's credentials.
- **Database outage:** the connection of a running application is cut; the status page stays up and probing resumes.

## Tech stack

| Layer | Choice |
|---|---|
| Language / framework | Java 21, Spring Boot 4, Spring Modulith |
| Persistence | PostgreSQL, Flyway |
| Testing | JUnit 5, Testcontainers, WireMock, ArchUnit |
| Delivery | GitHub Actions, Jib (multi-arch, distroless), GHCR, cosign + CycloneDX SBOM, Trivy, ArgoCD |
| Infrastructure | Terraform (OCI), k3s, Traefik, cert-manager, CloudNativePG |
| Observability | Micrometer, Prometheus, Grafana Alloy, Grafana Cloud |

## Roadmap

- [x] **M0** – Repository, guardrails, architecture docs
- [x] **M1** – Monitors CRUD + scheduled probing
- [x] **M2** – Incidents + notifications (outbox, retries, idempotency)
- [x] **M3** – Public status page (uptime, p95, error budget)
- [x] **M4** – Container image + CI
- [x] **M5a** – Kubernetes manifests, verified on local k3s and in CI
- [x] **M5b** – Free live demo through a Cloudflare tunnel ([ADR-0011](docs/adr/0011-free-live-demo.md))
- [ ] **Later** – Apply the cloud deployment (Terraform + k3s + ArgoCD + CloudNativePG + TLS, validated in CI) to a real server ([steps](docs/operations.md))
- [x] **M6** – Admin login and pages, Discord, metrics, dashboard and alert rules
- [x] **M7** – Load testing, tested failure modes, data retention, zero-downtime migrations, self-SLOs
- [ ] **Later** – Multi-tenancy

## License

[MIT](LICENSE)
